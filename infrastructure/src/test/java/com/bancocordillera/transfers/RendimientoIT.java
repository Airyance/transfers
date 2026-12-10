package com.bancocordillera.transfers;

import static org.assertj.core.api.Assertions.assertThat;

import com.bancocordillera.transfers.support.H2Aislada;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntFunction;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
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
 * Verificación no funcional (sección 6 y 7 del enunciado):
 * GET de cuentas con p95 ≤ 300 ms con 50 solicitudes concurrentes sobre una cuenta con 50.000
 * transferencias sintéticas; POST con p95 ≤ 500 ms.
 *
 * <p>Se ejecuta con {@code ./gradlew :infrastructure:rendimientoTest} y deja el resultado en
 * {@code infrastructure/build/reports/rendimiento/resultados.md}.
 */
@Tag("rendimiento")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "logging.level.com.bancocordillera.transfers.web.RegistroAccesoFilter=WARN")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Rendimiento (verificación no funcional)")
class RendimientoIT {

    private static final int FILAS_SINTETICAS = 50_000;
    private static final int CONCURRENCIA = 50;
    private static final int CALENTAMIENTO = 200;
    private static final int MEDICIONES_GET = 1_000;
    private static final int MEDICIONES_POST = 500;
    private static final long P95_MAXIMO_GET_MS = 300;
    private static final long P95_MAXIMO_POST_MS = 500;
    private static final Duration TIEMPO_MAXIMO = Duration.ofMinutes(3);
    private static final Path REPORTE = Path.of("build", "reports", "rendimiento", "resultados.md");

    @DynamicPropertySource
    static void baseDeDatosAislada(DynamicPropertyRegistry registry) {
        H2Aislada.registrar(registry);
    }

    @LocalServerPort
    private int puerto;

    @Autowired
    private DatabaseClient databaseClient;

    private WebClient webClient;
    private final List<String> lineasReporte = new ArrayList<>();

    private record Estadisticas(int muestras, long p50, long p95, long p99, long max, long errores) {
        String comoFila(String escenario, long umbral) {
            return String.format(Locale.ROOT, "| %s | %d | %d | %d | %d | %d | %d | ≤ %d | %s |",
                    escenario, muestras, p50, p95, p99, max, errores, umbral, p95 <= umbral ? "✅" : "❌");
        }
    }

    @BeforeAll
    void prepararDatos() {
        webClient = WebClient.builder().baseUrl("http://localhost:" + puerto + "/api/v1").build();

        // 50.000 transferencias históricas de CTA-5R6T (cliente Pyme simulado), en fechas contables pasadas
        databaseClient.sql("""
                        INSERT INTO transferencias (id, cuenta_origen_id, cuenta_destino_id, monto, descripcion,
                                                    fecha_hora_utc, fecha_contable, estado)
                        SELECT 'SYN-' || X, 'CTA-5R6T', 'CTA-9H4L', 1000, 'Sintetica',
                               TIMESTAMP WITH TIME ZONE '2025-01-01 15:00:00+00',
                               DATEADD('DAY', -(MOD(X, 700) + 2), CURRENT_DATE), 'COMPLETADA'
                        FROM SYSTEM_RANGE(1, %d)
                        """.formatted(FILAS_SINTETICAS))
                .fetch()
                .rowsUpdated()
                .block(TIEMPO_MAXIMO);

        Long filas = databaseClient.sql("SELECT COUNT(*) AS n FROM transferencias WHERE cuenta_origen_id = 'CTA-5R6T'")
                .map((row, meta) -> row.get("n", Long.class))
                .one()
                .block(TIEMPO_MAXIMO);
        assertThat(filas).isGreaterThanOrEqualTo(FILAS_SINTETICAS);

        lineasReporte.add("# Resultados de rendimiento");
        lineasReporte.add("");
        lineasReporte.add("- Fecha de ejecución (UTC): " + Instant.now());
        lineasReporte.add("- Cuenta medida: CTA-5R6T con " + filas + " transferencias (" + FILAS_SINTETICAS + " sintéticas)");
        lineasReporte.add("- Concurrencia: " + CONCURRENCIA + " solicitudes simultáneas; calentamiento previo de "
                + CALENTAMIENTO + " solicitudes no medidas");
        lineasReporte.add("- Entorno: servidor embebido (Netty) + H2 en memoria, cliente WebClient en la misma JVM y máquina");
        lineasReporte.add("- Procesadores disponibles: " + Runtime.getRuntime().availableProcessors()
                + " · Java " + System.getProperty("java.version"));
        lineasReporte.add("");
        lineasReporte.add("| Escenario | Muestras | p50 ms | p95 ms | p99 ms | máx ms | errores | umbral p95 | resultado |");
        lineasReporte.add("|---|---|---|---|---|---|---|---|---|");
    }

    // ---------- utilidades ----------

    private Mono<Long> medir(Mono<Integer> solicitud) {
        return Mono.defer(() -> {
            long inicio = System.nanoTime();
            return solicitud.map(status -> status >= 200 && status < 300
                    ? (System.nanoTime() - inicio) / 1_000_000
                    : -1L);
        });
    }

    private Mono<Integer> getCuentas() {
        return webClient.get().uri("/clientes/CLI-0012/cuentas")
                .accept(MediaType.APPLICATION_JSON)
                .header("X-Cliente-Id", "CLI-0012")
                .exchangeToMono(r -> r.releaseBody().thenReturn(r.statusCode().value()));
    }

    private Mono<Integer> postTransferencia(String origen, String destino) {
        return webClient.post().uri("/transferencias")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .header("X-Cliente-Id", "CLI-0012")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .bodyValue(Map.of("cuentaOrigenId", origen, "cuentaDestinoId", destino,
                        "monto", 1000, "descripcion", "Prueba rendimiento"))
                .exchangeToMono(r -> r.releaseBody().thenReturn(r.statusCode().value()));
    }

    private Estadisticas ejecutar(int cantidad, IntFunction<Mono<Integer>> solicitud) {
        List<Long> tiempos = Flux.range(0, cantidad)
                .flatMap(i -> medir(solicitud.apply(i)), CONCURRENCIA)
                .collectList()
                .block(TIEMPO_MAXIMO);
        List<Long> exitosos = new ArrayList<>(tiempos.stream().filter(t -> t >= 0).toList());
        Collections.sort(exitosos);
        long errores = tiempos.size() - exitosos.size();
        return new Estadisticas(tiempos.size(), percentil(exitosos, 50), percentil(exitosos, 95),
                percentil(exitosos, 99), exitosos.isEmpty() ? 0 : exitosos.getLast(), errores);
    }

    private static long percentil(List<Long> ordenados, int p) {
        if (ordenados.isEmpty()) {
            return 0;
        }
        int indice = (int) Math.ceil(p / 100.0 * ordenados.size()) - 1;
        return ordenados.get(Math.max(0, indice));
    }

    private void registrar(String linea) throws IOException {
        lineasReporte.add(linea);
        System.out.println("[rendimiento] " + linea);
        Files.createDirectories(REPORTE.getParent());
        Files.write(REPORTE, lineasReporte, StandardCharsets.UTF_8);
    }

    // ---------- mediciones ----------

    @Test
    @Order(0)
    void consultaDeAcumuladoDiario_debeUsarElIndiceCompuestoYNoRecorrerElHistorial() throws IOException {
        // Arrange: misma consulta que TransferenciaR2dbcAdapter.consultarMontoAcumuladoDia
        String explain = """
                EXPLAIN SELECT COALESCE(SUM(monto), 0) AS total FROM transferencias
                WHERE cuenta_origen_id = 'CTA-5R6T' AND fecha_contable = CURRENT_DATE AND estado = 'COMPLETADA'
                """;

        // Act
        String plan = databaseClient.sql(explain)
                .map((row, meta) -> row.get(0, String.class))
                .one()
                .block(TIEMPO_MAXIMO);

        // Assert
        registrar("<!-- plan acumulado diario: " + plan.replaceAll("\\s+", " ") + " -->");
        assertThat(plan).containsIgnoringCase("IDX_TRANSFERENCIA_ORIGEN_FECHA");
    }

    @Test
    @Order(1)
    void getCuentas_con50Concurrentes_debeTenerP95Menor300ms() throws IOException {
        // Arrange
        ejecutar(CALENTAMIENTO, i -> getCuentas());

        // Act
        Estadisticas resultado = ejecutar(MEDICIONES_GET, i -> getCuentas());

        // Assert
        registrar(resultado.comoFila("GET /clientes/CLI-0012/cuentas (cuenta con 50.000 transferencias)", P95_MAXIMO_GET_MS));
        assertThat(resultado.errores()).isZero();
        assertThat(resultado.p95()).isLessThanOrEqualTo(P95_MAXIMO_GET_MS);
    }

    @Test
    @Order(2)
    void postTransferencias_con50ConcurrentesEnCuentasDistintas_debeTenerP95Menor500ms() throws IOException {
        // Arrange: alterna el origen entre las dos cuentas del cliente (caso habitual)
        IntFunction<Mono<Integer>> alternado = i -> i % 2 == 0
                ? postTransferencia("CTA-5R6T", "CTA-9H4L")
                : postTransferencia("CTA-9H4L", "CTA-5R6T");
        ejecutar(CALENTAMIENTO / 4, alternado);

        // Act
        Estadisticas resultado = ejecutar(MEDICIONES_POST, alternado);

        // Assert
        registrar(resultado.comoFila("POST /transferencias (50 concurrentes, 2 cuentas origen)", P95_MAXIMO_POST_MS));
        assertThat(resultado.errores()).isZero();
        assertThat(resultado.p95()).isLessThanOrEqualTo(P95_MAXIMO_POST_MS);
    }

    @Test
    @Order(3)
    void postTransferencias_con50ConcurrentesSobreLaMismaCuenta_debeTenerP95Menor500ms() throws IOException {
        // Arrange: peor caso, todas compiten por el bloqueo de la misma fila (CTA-5R6T)
        IntFunction<Mono<Integer>> mismaCuenta = i -> postTransferencia("CTA-5R6T", "CTA-9H4L");

        // Act
        Estadisticas resultado = ejecutar(MEDICIONES_POST, mismaCuenta);

        // Assert
        registrar(resultado.comoFila("POST /transferencias (50 concurrentes, misma cuenta origen: peor caso)", P95_MAXIMO_POST_MS));
        assertThat(resultado.errores()).isZero();
        assertThat(resultado.p95()).isLessThanOrEqualTo(P95_MAXIMO_POST_MS);
    }
}
