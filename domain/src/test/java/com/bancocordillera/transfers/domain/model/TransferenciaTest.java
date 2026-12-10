package com.bancocordillera.transfers.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bancocordillera.transfers.domain.model.Transferencia.EstadoTransferencia;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Transferencia")
class TransferenciaTest {

    private static final Instant AHORA = Instant.parse("2026-12-10T15:00:00Z");
    private static final LocalDate FECHA_CONTABLE = LocalDate.parse("2026-12-10");

    @Test
    void crearCompletada_conDatosValidos_debeLimpiarDescripcionYMarcarCompletada() {
        // Arrange
        String descripcion = "  Pago arriendo  ";

        // Act
        Transferencia transferencia = Transferencia.crearCompletada(
                "TRF-1", "CTA-A", "CTA-B", new BigDecimal("1000"), descripcion, AHORA, FECHA_CONTABLE);

        // Assert
        assertThat(transferencia.descripcion()).isEqualTo("Pago arriendo");
        assertThat(transferencia.estado()).isEqualTo(EstadoTransferencia.COMPLETADA);
        assertThat(transferencia.fechaContable()).isEqualTo(FECHA_CONTABLE);
    }

    @Test
    @DisplayName("Documenta H3: descripción nula se convierte en vacía y el constructor la rechaza")
    void crearCompletada_conDescripcionNula_debeLanzarIllegalArgumentException() {
        // Arrange
        BigDecimal monto = new BigDecimal("1000");

        // Act & Assert
        assertThatThrownBy(() -> Transferencia.crearCompletada(
                "TRF-1", "CTA-A", "CTA-B", monto, null, AHORA, FECHA_CONTABLE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("descripción");
    }

    @Test
    void constructor_conMismaCuentaOrigenYDestino_debeLanzarIllegalArgumentException() {
        // Arrange
        BigDecimal monto = new BigDecimal("1000");

        // Act & Assert
        assertThatThrownBy(() -> new Transferencia("TRF-1", "CTA-A", "CTA-A", monto, "x",
                AHORA, FECHA_CONTABLE, EstadoTransferencia.COMPLETADA))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("misma");
    }

    @Test
    void constructor_conMontoCero_debeLanzarIllegalArgumentException() {
        // Arrange
        BigDecimal montoCero = BigDecimal.ZERO;

        // Act & Assert
        assertThatThrownBy(() -> new Transferencia("TRF-1", "CTA-A", "CTA-B", montoCero, "x",
                AHORA, FECHA_CONTABLE, EstadoTransferencia.COMPLETADA))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("mayor que cero");
    }

    @Test
    void constructor_conDescripcionNula_debeSerPermitido() {
        // Arrange & Act
        Transferencia transferencia = new Transferencia("TRF-1", "CTA-A", "CTA-B",
                BigDecimal.TEN, null, AHORA, FECHA_CONTABLE, EstadoTransferencia.RECHAZADA);

        // Assert
        assertThat(transferencia.descripcion()).isNull();
        assertThat(transferencia.estado()).isEqualTo(EstadoTransferencia.RECHAZADA);
    }

    @Test
    void constructor_conFechaContableNula_debeLanzarNullPointerException() {
        // Arrange
        BigDecimal monto = BigDecimal.TEN;

        // Act & Assert
        assertThatThrownBy(() -> new Transferencia("TRF-1", "CTA-A", "CTA-B", monto, "x",
                AHORA, null, EstadoTransferencia.COMPLETADA))
                .isInstanceOf(NullPointerException.class);
    }
}
