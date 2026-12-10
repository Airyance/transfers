package com.bancocordillera.transfers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;

import com.bancocordillera.transfers.application.port.TransferenciaRepositoryPort;
import com.bancocordillera.transfers.support.H2Aislada;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

/** Débito y crédito se aplican juntos o ninguno (requisito 5.1). */
@SpringBootTest
@AutoConfigureWebTestClient
@DisplayName("Atomicidad e integridad (integración)")
class TransfersAtomicidadIT {

    private static final Duration TIEMPO_MAXIMO = Duration.ofSeconds(30);

    @DynamicPropertySource
    static void baseDeDatosAislada(DynamicPropertyRegistry registry) {
        H2Aislada.registrar(registry);
    }

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private DatabaseClient databaseClient;

    @MockitoSpyBean
    private TransferenciaRepositoryPort transferenciaRepositoryPort;

    private BigDecimal saldoDe(String cuentaId) {
        return databaseClient.sql("SELECT saldo_disponible FROM cuentas WHERE id = :id")
                .bind("id", cuentaId)
                .map((row, meta) -> row.get("saldo_disponible", BigDecimal.class))
                .one()
                .block(TIEMPO_MAXIMO);
    }

    private long registrosIdempotencia(String clave) {
        return databaseClient.sql("SELECT COUNT(*) AS n FROM idempotencia WHERE idempotency_key = :k")
                .bind("k", clave)
                .map((row, meta) -> row.get("n", Long.class))
                .one()
                .block(TIEMPO_MAXIMO);
    }

    @Test
    void crearTransferencia_cuandoFallaGuardarTransferencia_debeRevertirDebitoYCredito() {
        // Arrange
        doReturn(Mono.error(new IllegalStateException("falla simulada de persistencia")))
                .when(transferenciaRepositoryPort).guardar(any());
        String clave = UUID.randomUUID().toString();
        BigDecimal saldoOrigenAntes = saldoDe("CTA-7Q2M");
        BigDecimal saldoDestinoAntes = saldoDe("CTA-3K9D");

        // Act
        WebTestClient.ResponseSpec respuesta = webTestClient.post().uri("/api/v1/transferencias")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .header("X-Cliente-Id", "CLI-0007")
                .header("Idempotency-Key", clave)
                .bodyValue(Map.of("cuentaOrigenId", "CTA-7Q2M", "cuentaDestinoId", "CTA-3K9D",
                        "monto", 250000, "descripcion", "Pago arriendo"))
                .exchange();

        // Assert
        respuesta.expectStatus().is5xxServerError()
                .expectBody()
                .jsonPath("$.codigo").isEqualTo("ERROR_INTERNO")
                .jsonPath("$.mensaje").isEqualTo("No fue posible procesar la solicitud.");
        assertThat(saldoDe("CTA-7Q2M")).isEqualByComparingTo(saldoOrigenAntes);
        assertThat(saldoDe("CTA-3K9D")).isEqualByComparingTo(saldoDestinoAntes);
        assertThat(registrosIdempotencia(clave)).isZero();
    }

    @Test
    void restriccionDeBaseDeDatos_debeRechazarSaldoNegativo() {
        // Arrange
        Mono<Long> actualizacionInvalida = databaseClient
                .sql("UPDATE cuentas SET saldo_disponible = -1 WHERE id = 'CTA-7Q2M'")
                .fetch()
                .rowsUpdated();

        // Act & Assert
        StepVerifier.create(actualizacionInvalida)
                .expectError(DataIntegrityViolationException.class)
                .verify(TIEMPO_MAXIMO);
    }
}
