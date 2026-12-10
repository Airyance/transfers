package com.bancocordillera.transfers.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("ComprobanteTransferencia")
class ComprobanteTransferenciaTest {

    @Test
    void constructor_conDatosValidos_debeCrearComprobante() {
        // Arrange & Act
        ComprobanteTransferencia comprobante = new ComprobanteTransferencia(
                "TRF-1", LocalDate.parse("2026-12-09"), new BigDecimal("250000"), new BigDecimal("7600000"));

        // Assert
        assertThat(comprobante.transferenciaId()).isEqualTo("TRF-1");
        assertThat(comprobante.saldoDisponibleOrigen()).isEqualByComparingTo("7600000");
    }

    @Test
    void constructor_conFechaContableNula_debeLanzarNullPointerException() {
        // Arrange
        LocalDate fechaNula = null;

        // Act & Assert
        assertThatThrownBy(() -> new ComprobanteTransferencia("TRF-1", fechaNula, BigDecimal.ONE, BigDecimal.ONE))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("fecha contable");
    }
}
