package com.bancocordillera.transfers;

import static org.assertj.core.api.Assertions.assertThat;

import com.bancocordillera.transfers.support.H2Aislada;
import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * Pruebas de integración de punta a punta: router → handler → casos de uso → adaptadores R2DBC → H2 (Liquibase).
 * Cada clase usa una base H2 en memoria propia para no compartir saldos con otras pruebas.
 */
@SpringBootTest
@AutoConfigureWebTestClient
@DisplayName("API de transferencias (integración)")
class TransfersApiIT {

    private static final String CLIENTE = "CLI-0007";

    @DynamicPropertySource
    static void baseDeDatosAislada(DynamicPropertyRegistry registry) {
        H2Aislada.registrar(registry);
    }

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private DatabaseClient databaseClient;

    private BigDecimal saldoDe(String cuentaId) {
        return databaseClient.sql("SELECT saldo_disponible FROM cuentas WHERE id = :id")
                .bind("id", cuentaId)
                .map((row, meta) -> row.get("saldo_disponible", BigDecimal.class))
                .one()
                .block();
    }

    private WebTestClient.ResponseSpec postTransferencia(String clave, Map<String, Object> body) {
        return webTestClient.post().uri("/api/v1/transferencias")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .header("X-Cliente-Id", CLIENTE)
                .header("Idempotency-Key", clave)
                .bodyValue(body)
                .exchange();
    }

    private WebTestClient.ResponseSpec postJsonCrudo(String json) {
        return webTestClient.post().uri("/api/v1/transferencias")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .header("X-Cliente-Id", CLIENTE)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .bodyValue(json)
                .exchange();
    }

    private static Map<String, Object> body(String origen, String destino, long monto) {
        return Map.of("cuentaOrigenId", origen, "cuentaDestinoId", destino,
                "monto", monto, "descripcion", "Pago arriendo");
    }

    @Nested
    @DisplayName("GET /api/v1/clientes/{clienteId}/cuentas")
    class ConsultarCuentas {

        @Test
        void obtenerCuentas_conClienteAutenticado_debeListarCuentasEnmascaradas() {
            // Arrange
            String uri = "/api/v1/clientes/" + CLIENTE + "/cuentas";

            // Act
            WebTestClient.ResponseSpec respuesta = webTestClient.get().uri(uri)
                    .accept(MediaType.APPLICATION_JSON)
                    .header("X-Cliente-Id", CLIENTE)
                    .exchange();

            // Assert
            respuesta.expectStatus().isOk()
                    .expectBody()
                    .jsonPath("$.length()").isEqualTo(3)
                    .jsonPath("$[?(@.id == 'CTA-7Q2M')].numeroEnmascarado").isEqualTo("••••4821")
                    .jsonPath("$[?(@.id == 'CTA-8W1P')].estado").isEqualTo("BLOQUEADA")
                    .jsonPath("$[0].fechaContable").exists()
                    .jsonPath("$[0].topeDisponible").exists();
        }

        @Test
        void obtenerCuentas_debeProhibirQueElNavegadorGuardeSaldosEnCache() {
            // Arrange
            String uri = "/api/v1/clientes/" + CLIENTE + "/cuentas";

            // Act
            WebTestClient.ResponseSpec respuesta = webTestClient.get().uri(uri)
                    .accept(MediaType.APPLICATION_JSON)
                    .header("X-Cliente-Id", CLIENTE)
                    .exchange();

            // Assert
            respuesta.expectStatus().isOk()
                    .expectHeader().cacheControl(org.springframework.http.CacheControl.noStore())
                    .expectHeader().valueEquals("X-Content-Type-Options", "nosniff");
        }

        @Test
        void obtenerCuentas_conErrorTambienDebeProhibirCache() {
            // Arrange
            String uri = "/api/v1/clientes/" + CLIENTE + "/cuentas";

            // Act
            WebTestClient.ResponseSpec respuesta = webTestClient.get().uri(uri)
                    .accept(MediaType.APPLICATION_JSON)
                    .header("X-Cliente-Id", "CLI-OTRO")
                    .exchange();

            // Assert
            respuesta.expectStatus().isForbidden()
                    .expectHeader().cacheControl(org.springframework.http.CacheControl.noStore());
        }

        @Test
        void obtenerCuentas_conHeaderDeOtroCliente_debeResponder403() {
            // Arrange
            String uri = "/api/v1/clientes/" + CLIENTE + "/cuentas";

            // Act
            WebTestClient.ResponseSpec respuesta = webTestClient.get().uri(uri)
                    .accept(MediaType.APPLICATION_JSON)
                    .header("X-Cliente-Id", "CLI-0012")
                    .exchange();

            // Assert
            respuesta.expectStatus().isForbidden()
                    .expectBody().jsonPath("$.codigo").isEqualTo("ACCESO_DENEGADO");
        }
    }

    @Nested
    @DisplayName("POST /api/v1/transferencias")
    class CrearTransferencia {

        @Test
        void crearTransferencia_conDatosValidos_debeAplicarYActualizarSaldos() {
            // Arrange
            BigDecimal saldoOrigenAntes = saldoDe("CTA-7Q2M");
            BigDecimal saldoDestinoAntes = saldoDe("CTA-3K9D");

            // Act
            WebTestClient.ResponseSpec respuesta = postTransferencia(
                    UUID.randomUUID().toString(), body("CTA-7Q2M", "CTA-3K9D", 250000));

            // Assert
            respuesta.expectStatus().isCreated()
                    .expectBody()
                    .jsonPath("$.estado").isEqualTo("APLICADA")
                    .jsonPath("$.id").value(id -> assertThat((String) id).matches("^TRF-[0-9A-F]{8}$"))
                    .jsonPath("$.monto").isEqualTo(250000);
            assertThat(saldoDe("CTA-7Q2M")).isEqualByComparingTo(saldoOrigenAntes.subtract(new BigDecimal("250000")));
            assertThat(saldoDe("CTA-3K9D")).isEqualByComparingTo(saldoDestinoAntes.add(new BigDecimal("250000")));
        }

        @Test
        void crearTransferencia_conMismaClaveYMismoCuerpo_debeRepetirRespuestaSinDobleDebito() {
            // Arrange
            String clave = UUID.randomUUID().toString();
            Map<String, Object> cuerpo = body("CTA-7Q2M", "CTA-3K9D", 100000);
            String primera = new String(postTransferencia(clave, cuerpo)
                    .expectStatus().isCreated()
                    .expectBody().returnResult().getResponseBodyContent());
            BigDecimal saldoTrasPrimera = saldoDe("CTA-7Q2M");

            // Act
            String segunda = new String(postTransferencia(clave, cuerpo)
                    .expectStatus().isCreated()
                    .expectBody().returnResult().getResponseBodyContent());

            // Assert
            assertThat((String) JsonPath.read(segunda, "$.id")).isEqualTo(JsonPath.read(primera, "$.id"));
            assertThat(saldoDe("CTA-7Q2M")).isEqualByComparingTo(saldoTrasPrimera);
        }

        @Test
        void crearTransferencia_conMismaClaveYCuerpoDistinto_debeResponder409() {
            // Arrange
            String clave = UUID.randomUUID().toString();
            postTransferencia(clave, body("CTA-7Q2M", "CTA-3K9D", 5000)).expectStatus().isCreated();

            // Act
            WebTestClient.ResponseSpec respuesta = postTransferencia(clave, body("CTA-7Q2M", "CTA-3K9D", 6000));

            // Assert
            respuesta.expectStatus().isEqualTo(HttpStatus.CONFLICT)
                    .expectBody().jsonPath("$.codigo").isEqualTo("IDEMPOTENCIA_CONFLICTO");
        }

        @Test
        void crearTransferencia_conMismaClaveEnClientesDistintos_debeAplicarAmbas() {
            // Arrange: la idempotencia es por (clave, cliente); otro cliente puede usar la misma clave
            String clave = UUID.randomUUID().toString();
            postTransferencia(clave, body("CTA-7Q2M", "CTA-3K9D", 1000)).expectStatus().isCreated();

            // Act
            WebTestClient.ResponseSpec respuesta = webTestClient.post().uri("/api/v1/transferencias")
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .header("X-Cliente-Id", "CLI-0012")
                    .header("Idempotency-Key", clave)
                    .bodyValue(body("CTA-5R6T", "CTA-9H4L", 1000))
                    .exchange();

            // Assert
            respuesta.expectStatus().isCreated()
                    .expectBody().jsonPath("$.estado").isEqualTo("APLICADA");
        }

        @Test
        void crearTransferencia_desdeCuentaBloqueada_debeResponder422() {
            // Arrange
            Map<String, Object> cuerpo = body("CTA-8W1P", "CTA-7Q2M", 1000);

            // Act
            WebTestClient.ResponseSpec respuesta = postTransferencia(UUID.randomUUID().toString(), cuerpo);

            // Assert
            respuesta.expectStatus().isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT)
                    .expectBody().jsonPath("$.codigo").isEqualTo("CUENTA_NO_HABILITADA");
        }

        @Test
        void crearTransferencia_haciaCuentaBloqueada_debeAplicarYAcreditarla() {
            // Arrange: el contrato solo rechaza el ORIGEN bloqueado ("Cuenta BLOQUEADA: no puede debitarse")
            BigDecimal saldoDestinoAntes = saldoDe("CTA-8W1P");
            Map<String, Object> cuerpo = body("CTA-7Q2M", "CTA-8W1P", 1000);

            // Act
            WebTestClient.ResponseSpec respuesta = postTransferencia(UUID.randomUUID().toString(), cuerpo);

            // Assert
            respuesta.expectStatus().isCreated()
                    .expectBody().jsonPath("$.estado").isEqualTo("APLICADA");
            assertThat(saldoDe("CTA-8W1P")).isEqualByComparingTo(saldoDestinoAntes.add(new BigDecimal("1000")));
        }

        @Test
        void crearTransferencia_conSaldoInsuficiente_debeResponder422() {
            // Arrange: CTA-3K9D tiene ~1.200.000 de saldo
            Map<String, Object> cuerpo = body("CTA-3K9D", "CTA-7Q2M", 4000000);

            // Act
            WebTestClient.ResponseSpec respuesta = postTransferencia(UUID.randomUUID().toString(), cuerpo);

            // Assert
            respuesta.expectStatus().isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT)
                    .expectBody().jsonPath("$.codigo").isEqualTo("SALDO_INSUFICIENTE");
        }

        @Test
        void crearTransferencia_haciaCuentaDeOtroCliente_debeResponder403() {
            // Arrange
            Map<String, Object> cuerpo = body("CTA-7Q2M", "CTA-5R6T", 1000);

            // Act
            WebTestClient.ResponseSpec respuesta = postTransferencia(UUID.randomUUID().toString(), cuerpo);

            // Assert
            respuesta.expectStatus().isForbidden()
                    .expectBody().jsonPath("$.codigo").isEqualTo("ACCESO_DENEGADO");
        }

        @Test
        void crearTransferencia_conMontoFueraDeRango_debeResponder400() {
            // Arrange
            Map<String, Object> cuerpo = body("CTA-7Q2M", "CTA-3K9D", 500);

            // Act
            WebTestClient.ResponseSpec respuesta = postTransferencia(UUID.randomUUID().toString(), cuerpo);

            // Assert
            respuesta.expectStatus().isBadRequest()
                    .expectBody().jsonPath("$.codigo").isEqualTo("DATOS_INVALIDOS");
        }

        @Test
        void crearTransferencia_sinIdempotencyKey_debeResponder400() {
            // Arrange
            Map<String, Object> cuerpo = body("CTA-7Q2M", "CTA-3K9D", 1000);

            // Act
            WebTestClient.ResponseSpec respuesta = webTestClient.post().uri("/api/v1/transferencias")
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .header("X-Cliente-Id", CLIENTE)
                    .bodyValue(cuerpo)
                    .exchange();

            // Assert
            respuesta.expectStatus().isBadRequest()
                    .expectBody().jsonPath("$.mensaje").value(m -> assertThat((String) m).contains("Idempotency-Key"));
        }

        @Test
        void crearTransferencia_sinClienteId_debeResponder403() {
            // Arrange
            Map<String, Object> cuerpo = body("CTA-7Q2M", "CTA-3K9D", 1000);

            // Act
            WebTestClient.ResponseSpec respuesta = webTestClient.post().uri("/api/v1/transferencias")
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .header("Idempotency-Key", UUID.randomUUID().toString())
                    .bodyValue(cuerpo)
                    .exchange();

            // Assert
            respuesta.expectStatus().isForbidden();
        }

        @Test
        @DisplayName("Supuesto: cuenta inexistente responde 403 para no revelar qué cuentas existen")
        void crearTransferencia_conOrigenInexistente_debeResponder403() {
            // Arrange
            Map<String, Object> cuerpo = body("CTA-NOEX", "CTA-7Q2M", 1000);

            // Act
            WebTestClient.ResponseSpec respuesta = postTransferencia(UUID.randomUUID().toString(), cuerpo);

            // Assert
            respuesta.expectStatus().isForbidden()
                    .expectBody().jsonPath("$.codigo").isEqualTo("ACCESO_DENEGADO");
        }

        @Test
        void crearTransferencia_conMismaCuenta_debeResponder422MismaCuenta() {
            // Arrange
            Map<String, Object> cuerpo = body("CTA-7Q2M", "CTA-7Q2M", 1000);

            // Act
            WebTestClient.ResponseSpec respuesta = postTransferencia(UUID.randomUUID().toString(), cuerpo);

            // Assert
            respuesta.expectStatus().isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT)
                    .expectBody().jsonPath("$.codigo").isEqualTo("MISMA_CUENTA");
        }

        @Test
        void crearTransferencia_desdeCuentaOrigenDeOtroCliente_debeResponder403() {
            // Arrange: CTA-5R6T pertenece a CLI-0012
            Map<String, Object> cuerpo = body("CTA-5R6T", "CTA-7Q2M", 1000);

            // Act
            WebTestClient.ResponseSpec respuesta = postTransferencia(UUID.randomUUID().toString(), cuerpo);

            // Assert
            respuesta.expectStatus().isForbidden()
                    .expectBody().jsonPath("$.codigo").isEqualTo("ACCESO_DENEGADO");
        }

        @Test
        void crearTransferencia_conIdempotencyKeyQueNoEsUuid_debeResponder400() {
            // Arrange
            Map<String, Object> cuerpo = body("CTA-7Q2M", "CTA-3K9D", 1000);

            // Act
            WebTestClient.ResponseSpec respuesta = postTransferencia("clave-no-uuid", cuerpo);

            // Assert
            respuesta.expectStatus().isBadRequest()
                    .expectBody().jsonPath("$.codigo").isEqualTo("DATOS_INVALIDOS");
        }

        @Test
        void crearTransferencia_conMontoNoNumerico_debeResponder400() {
            // Arrange
            String cuerpo = "{\"cuentaOrigenId\":\"CTA-7Q2M\",\"cuentaDestinoId\":\"CTA-3K9D\","
                    + "\"monto\":\"abc\",\"descripcion\":\"Pago\"}";

            // Act
            WebTestClient.ResponseSpec respuesta = postJsonCrudo(cuerpo);

            // Assert
            respuesta.expectStatus().isBadRequest()
                    .expectBody().jsonPath("$.codigo").isEqualTo("DATOS_INVALIDOS");
        }

        @Test
        void crearTransferencia_conJsonMalFormado_debeResponder400() {
            // Arrange
            String cuerpo = "{\"cuentaOrigenId\":";

            // Act
            WebTestClient.ResponseSpec respuesta = postJsonCrudo(cuerpo);

            // Assert
            respuesta.expectStatus().isBadRequest()
                    .expectBody().jsonPath("$.codigo").isEqualTo("DATOS_INVALIDOS");
        }

        @Test
        void crearTransferencia_conMontoDecimal_debeResponder400() {
            // Arrange
            String cuerpo = "{\"cuentaOrigenId\":\"CTA-7Q2M\",\"cuentaDestinoId\":\"CTA-3K9D\","
                    + "\"monto\":1000.5,\"descripcion\":\"Pago\"}";

            // Act
            WebTestClient.ResponseSpec respuesta = postJsonCrudo(cuerpo);

            // Assert
            respuesta.expectStatus().isBadRequest()
                    .expectBody().jsonPath("$.codigo").isEqualTo("DATOS_INVALIDOS");
        }

        @Test
        void crearTransferencia_respuesta_debeTenerMontosEnteros() {
            // Arrange
            Map<String, Object> cuerpo = body("CTA-7Q2M", "CTA-3K9D", 1000);

            // Act
            WebTestClient.ResponseSpec respuesta = postTransferencia(UUID.randomUUID().toString(), cuerpo);

            // Assert
            respuesta.expectStatus().isCreated()
                    .expectBody(String.class)
                    .value(json -> {
                        assertThat((Object) JsonPath.read(json, "$.saldoDisponibleOrigen")).isInstanceOfAny(Integer.class, Long.class);
                        assertThat((Object) JsonPath.read(json, "$.monto")).isInstanceOfAny(Integer.class, Long.class);
                    });
        }
    }

    @Nested
    @DisplayName("Errores HTTP genéricos")
    class ErroresGenericos {

        @Test
        void rutaInexistente_debeResponder404ConFormatoDelContrato() {
            // Arrange
            String uri = "/api/v1/no-existe";

            // Act
            WebTestClient.ResponseSpec respuesta = webTestClient.get().uri(uri)
                    .accept(MediaType.APPLICATION_JSON)
                    .exchange();

            // Assert
            respuesta.expectStatus().isNotFound()
                    .expectBody()
                    .jsonPath("$.codigo").isEqualTo("RECURSO_NO_ENCONTRADO")
                    .jsonPath("$.mensaje").exists();
        }

        @Test
        void obtenerCuentas_respuesta_debeTenerMontosEnteros() {
            // Arrange
            String uri = "/api/v1/clientes/" + CLIENTE + "/cuentas";

            // Act
            WebTestClient.ResponseSpec respuesta = webTestClient.get().uri(uri)
                    .accept(MediaType.APPLICATION_JSON)
                    .header("X-Cliente-Id", CLIENTE)
                    .exchange();

            // Assert
            respuesta.expectStatus().isOk()
                    .expectBody(String.class)
                    .value(json -> {
                        assertThat((Object) JsonPath.read(json, "$[0].saldoDisponible")).isInstanceOfAny(Integer.class, Long.class);
                        assertThat((Object) JsonPath.read(json, "$[0].topeDisponible")).isInstanceOfAny(Integer.class, Long.class);
                    });
        }
    }
}
