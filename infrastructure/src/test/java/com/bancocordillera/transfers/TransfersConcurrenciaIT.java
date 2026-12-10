package com.bancocordillera.transfers;

import static org.assertj.core.api.Assertions.assertThat;

import com.bancocordillera.transfers.support.H2Aislada;
import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntFunction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Concurrencia real: servidor en puerto aleatorio y solicitudes HTTP simultáneas.
 * Verifica que el saldo nunca queda negativo, que el tope diario no se supera, que el dinero
 * se conserva y que una misma Idempotency-Key no aplica dos veces la transferencia.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DisplayName("Concurrencia de transferencias (integración)")
class TransfersConcurrenciaIT {

    private static final Duration TIEMPO_MAXIMO = Duration.ofSeconds(60);

    @DynamicPropertySource
    static void baseDeDatosAislada(DynamicPropertyRegistry registry) {
        H2Aislada.registrar(registry);
    }

    @LocalServerPort
    private int puerto;

    @Autowired
    private DatabaseClient databaseClient;

    private WebClient webClient;

    private record Respuesta(int status, String cuerpo) {
        String codigo() {
            return cuerpo.contains("\"codigo\"") ? JsonPath.read(cuerpo, "$.codigo") : null;
        }
    }

    @BeforeEach
    void setUp() {
        webClient = WebClient.builder().baseUrl("http://localhost:" + puerto + "/api/v1").build();
    }

    // ---------- utilidades ----------

    private Mono<Respuesta> transferir(String cliente, String clave, String origen, String destino, long monto) {
        return webClient.post().uri("/transferencias")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .header("X-Cliente-Id", cliente)
                .header("Idempotency-Key", clave)
                .bodyValue(Map.of("cuentaOrigenId", origen, "cuentaDestinoId", destino,
                        "monto", monto, "descripcion", "Prueba concurrencia"))
                .exchangeToMono(r -> r.bodyToMono(String.class).defaultIfEmpty("")
                        .map(cuerpo -> new Respuesta(r.statusCode().value(), cuerpo)));
    }

    private List<Respuesta> enParalelo(int cantidad, IntFunction<Mono<Respuesta>> solicitud) {
        return Flux.range(0, cantidad)
                .flatMap(solicitud::apply, cantidad)
                .collectList()
                .block(TIEMPO_MAXIMO);
    }

    private BigDecimal saldoDe(String cuentaId) {
        return databaseClient.sql("SELECT saldo_disponible FROM cuentas WHERE id = :id")
                .bind("id", cuentaId)
                .map((row, meta) -> row.get("saldo_disponible", BigDecimal.class))
                .one()
                .block(TIEMPO_MAXIMO);
    }

    private BigDecimal saldoTotal() {
        return databaseClient.sql("SELECT SUM(saldo_disponible) AS total FROM cuentas")
                .map((row, meta) -> row.get("total", BigDecimal.class))
                .one()
                .block(TIEMPO_MAXIMO);
    }

    private long topeDisponible(String cliente, String cuentaId) {
        String json = webClient.get().uri("/clientes/{c}/cuentas", cliente)
                .accept(MediaType.APPLICATION_JSON)
                .header("X-Cliente-Id", cliente)
                .retrieve()
                .bodyToMono(String.class)
                .block(TIEMPO_MAXIMO);
        List<Number> topes = JsonPath.read(json, "$[?(@.id == '" + cuentaId + "')].topeDisponible");
        return topes.getFirst().longValue();
    }

    private static long contar(List<Respuesta> respuestas, int status) {
        return respuestas.stream().filter(r -> r.status() == status).count();
    }

    // ---------- pruebas ----------

    @Test
    void transferenciasSimultaneas_queSuperanElSaldo_noDebenDejarSaldoNegativoNiPerderDinero() {
        // Arrange: CTA-3K9D tiene 1.200.000; 20 débitos de 100.000 suman 2.000.000
        BigDecimal saldoInicialOrigen = saldoDe("CTA-3K9D");
        BigDecimal totalInicial = saldoTotal();
        long monto = 100_000;
        long esperadasExitosas = saldoInicialOrigen.longValueExact() / monto;

        // Act
        List<Respuesta> respuestas = enParalelo(20, i ->
                transferir("CLI-0007", UUID.randomUUID().toString(), "CTA-3K9D", "CTA-7Q2M", monto));

        // Assert
        assertThat(contar(respuestas, 201)).isEqualTo(esperadasExitosas);
        assertThat(respuestas).filteredOn(r -> r.status() != 201)
                .allSatisfy(r -> {
                    assertThat(r.status()).isEqualTo(422);
                    assertThat(r.codigo()).isEqualTo("SALDO_INSUFICIENTE");
                });
        assertThat(saldoDe("CTA-3K9D")).isEqualByComparingTo(
                saldoInicialOrigen.subtract(BigDecimal.valueOf(esperadasExitosas * monto)));
        assertThat(saldoDe("CTA-3K9D")).isGreaterThanOrEqualTo(BigDecimal.ZERO);
        assertThat(saldoTotal()).isEqualByComparingTo(totalInicial);
    }

    @Test
    void transferenciasSimultaneas_queSuperanElTope_noDebenExcederElTopeDiario() {
        // Arrange: CTA-5R6T tiene saldo suficiente (22.400.000); el límite es el tope diario
        long monto = 2_000_000;
        long topeInicial = topeDisponible("CLI-0012", "CTA-5R6T");
        long esperadasExitosas = Math.min(10, topeInicial / monto);

        // Act
        List<Respuesta> respuestas = enParalelo(10, i ->
                transferir("CLI-0012", UUID.randomUUID().toString(), "CTA-5R6T", "CTA-9H4L", monto));

        // Assert
        assertThat(contar(respuestas, 201)).isEqualTo(esperadasExitosas);
        assertThat(respuestas).filteredOn(r -> r.status() != 201)
                .allSatisfy(r -> assertThat(r.codigo()).isEqualTo("TOPE_DIARIO_EXCEDIDO"));
        assertThat(topeDisponible("CLI-0012", "CTA-5R6T"))
                .isEqualTo(topeInicial - esperadasExitosas * monto)
                .isGreaterThanOrEqualTo(0);
    }

    @Test
    void solicitudesSimultaneas_conLaMismaIdempotencyKey_debenAplicarUnaSolaVez() {
        // Arrange
        String clave = UUID.randomUUID().toString();
        BigDecimal saldoInicial = saldoDe("CTA-9H4L");
        long monto = 1_000;

        // Act
        List<Respuesta> respuestas = enParalelo(10, i ->
                transferir("CLI-0012", clave, "CTA-9H4L", "CTA-5R6T", monto));

        // Assert
        assertThat(respuestas).allSatisfy(r -> assertThat(r.status()).isEqualTo(201));
        assertThat(respuestas.stream().map(r -> (String) JsonPath.read(r.cuerpo(), "$.id")).distinct())
                .hasSize(1);
        assertThat(saldoDe("CTA-9H4L")).isEqualByComparingTo(saldoInicial.subtract(BigDecimal.valueOf(monto)));
    }

    @Test
    void transferenciasCruzadasSimultaneas_noDebenInterbloquearseNiPerderDinero() {
        // Arrange: A→B y B→A al mismo tiempo; el bloqueo ordenado por id evita el interbloqueo
        BigDecimal totalInicial = saldoTotal();

        // Act
        List<Respuesta> respuestas = enParalelo(20, i -> i % 2 == 0
                ? transferir("CLI-0012", UUID.randomUUID().toString(), "CTA-9H4L", "CTA-5R6T", 1_000)
                : transferir("CLI-0012", UUID.randomUUID().toString(), "CTA-5R6T", "CTA-9H4L", 1_000));

        // Assert
        assertThat(respuestas).allSatisfy(r -> assertThat(r.status()).isIn(201, 422));
        assertThat(contar(respuestas, 201)).isPositive();
        assertThat(saldoTotal()).isEqualByComparingTo(totalInicial);
    }
}
