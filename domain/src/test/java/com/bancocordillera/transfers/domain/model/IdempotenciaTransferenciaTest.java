package com.bancocordillera.transfers.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("IdempotenciaTransferencia")
class IdempotenciaTransferenciaTest {

    private static final Instant AHORA = Instant.parse("2026-12-10T15:00:00Z");
    private static final ComprobanteTransferencia COMPROBANTE = new ComprobanteTransferencia(
            "TRF-1", LocalDate.parse("2026-12-10"), new BigDecimal("1000"), new BigDecimal("9000"));

    private static IdempotenciaTransferencia registro(String clave) {
        return new IdempotenciaTransferencia(clave, "CLI-1", "hash-abc", COMPROBANTE, AHORA);
    }

    @Test
    void constructor_conDatosValidos_debeConservarElComprobante() {
        // Arrange & Act
        IdempotenciaTransferencia registro = registro("clave-1");

        // Assert
        assertThat(registro.comprobante()).isEqualTo(COMPROBANTE);
        assertThat(registro.creadoEnUtc()).isEqualTo(AHORA);
    }

    @Test
    void constructor_conClaveEnBlanco_debeLanzarIllegalArgumentException() {
        // Arrange
        String claveEnBlanco = "   ";

        // Act & Assert
        assertThatThrownBy(() -> registro(claveEnBlanco))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("vacía");
    }

    @Test
    void constructor_conClaveNula_debeLanzarNullPointerException() {
        // Arrange
        String claveNula = null;

        // Act & Assert
        assertThatThrownBy(() -> registro(claveNula))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void constructor_conComprobanteNulo_debeLanzarNullPointerException() {
        // Arrange
        ComprobanteTransferencia comprobanteNulo = null;

        // Act & Assert
        assertThatThrownBy(() -> new IdempotenciaTransferencia("clave-1", "CLI-1", "hash", comprobanteNulo, AHORA))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("comprobante");
    }

    @Test
    void coincideConHash_conMismoHash_debeRetornarTrue() {
        // Arrange
        IdempotenciaTransferencia registro = registro("clave-1");

        // Act
        boolean coincide = registro.coincideConHash("hash-abc");

        // Assert
        assertThat(coincide).isTrue();
    }

    @Test
    void coincideConHash_conHashDistinto_debeRetornarFalse() {
        // Arrange
        IdempotenciaTransferencia registro = registro("clave-1");

        // Act
        boolean coincide = registro.coincideConHash("otro-hash");

        // Assert
        assertThat(coincide).isFalse();
    }
}
