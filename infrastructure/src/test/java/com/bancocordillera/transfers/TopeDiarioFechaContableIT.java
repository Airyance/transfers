package com.bancocordillera.transfers;

import com.bancocordillera.transfers.support.H2Aislada;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * Tope diario de punta a punta con un reloj fijo: miércoles 2026-12-09 10:00 en Bogotá.
 * Con los datos semilla, CTA-7Q2M ya transfirió 7.500.000 en esa fecha contable (TRF-0002 y TRF-0003),
 * así que su tope disponible es 2.500.000: el mismo ejemplo del contrato 4.2.
 */
@SpringBootTest
@AutoConfigureWebTestClient
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Tope diario por fecha contable (integración, reloj fijo)")
class TopeDiarioFechaContableIT {

    @TestConfiguration
    static class RelojFijo {
        @Bean
        @Primary
        Clock relojFijo() {
            return Clock.fixed(Instant.parse("2026-12-09T15:00:00Z"), ZoneOffset.UTC);
        }
    }

    @DynamicPropertySource
    static void baseDeDatosAislada(DynamicPropertyRegistry registry) {
        H2Aislada.registrar(registry);
    }

    @Autowired
    private WebTestClient webTestClient;

    private WebTestClient.ResponseSpec obtenerCuentas() {
        return webTestClient.get().uri("/api/v1/clientes/CLI-0007/cuentas")
                .accept(MediaType.APPLICATION_JSON)
                .header("X-Cliente-Id", "CLI-0007")
                .exchange();
    }

    private WebTestClient.ResponseSpec transferir(long monto) {
        return webTestClient.post().uri("/api/v1/transferencias")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .header("X-Cliente-Id", "CLI-0007")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .bodyValue(Map.of("cuentaOrigenId", "CTA-7Q2M", "cuentaDestinoId", "CTA-3K9D",
                        "monto", monto, "descripcion", "Pago arriendo"))
                .exchange();
    }

    @Test
    @Order(1)
    void obtenerCuentas_conDatosSemilla_debeCoincidirConElEjemploDelContrato() {
        // Arrange: reloj fijo y datos semilla

        // Act
        WebTestClient.ResponseSpec respuesta = obtenerCuentas();

        // Assert
        respuesta.expectStatus().isOk()
                .expectBody()
                .jsonPath("$[?(@.id == 'CTA-7Q2M')].fechaContable").isEqualTo("2026-12-09")
                .jsonPath("$[?(@.id == 'CTA-7Q2M')].saldoDisponible").isEqualTo(7850000)
                .jsonPath("$[?(@.id == 'CTA-7Q2M')].topeDisponible").isEqualTo(2500000)
                .jsonPath("$[?(@.id == 'CTA-3K9D')].topeDisponible").isEqualTo(10000000);
    }

    @Test
    @Order(2)
    void crearTransferencia_porUnPesoMasQueElTopeDisponible_debeResponder422() {
        // Arrange
        long monto = 2_500_001;

        // Act
        WebTestClient.ResponseSpec respuesta = transferir(monto);

        // Assert
        respuesta.expectStatus().isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT)
                .expectBody().jsonPath("$.codigo").isEqualTo("TOPE_DIARIO_EXCEDIDO");
    }

    @Test
    @Order(3)
    void crearTransferencia_porExactamenteElTopeDisponible_debeAplicarEnLaFechaContable() {
        // Arrange
        long monto = 2_500_000;

        // Act
        WebTestClient.ResponseSpec respuesta = transferir(monto);

        // Assert
        respuesta.expectStatus().isCreated()
                .expectBody()
                .jsonPath("$.fechaContable").isEqualTo("2026-12-09")
                .jsonPath("$.monto").isEqualTo(2500000)
                .jsonPath("$.saldoDisponibleOrigen").isEqualTo(5350000);
    }

    @Test
    @Order(4)
    void obtenerCuentas_despuesDeAgotarElTope_debeMostrarTopeCero() {
        // Arrange: la prueba anterior consumió el tope

        // Act
        WebTestClient.ResponseSpec respuesta = obtenerCuentas();

        // Assert
        respuesta.expectStatus().isOk()
                .expectBody()
                .jsonPath("$[?(@.id == 'CTA-7Q2M')].topeDisponible").isEqualTo(0);
    }

    @Test
    @Order(5)
    void crearTransferencia_conTopeAgotado_debeResponder422() {
        // Arrange
        long montoMinimo = 1_000;

        // Act
        WebTestClient.ResponseSpec respuesta = transferir(montoMinimo);

        // Assert
        respuesta.expectStatus().isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT)
                .expectBody().jsonPath("$.codigo").isEqualTo("TOPE_DIARIO_EXCEDIDO");
    }
}
