package com.bancocordillera.transfers.dtos.request;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bancocordillera.transfers.domain.exception.SolicitudInvalidaException;
import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("TransferenciaRequest.validar")
class TransferenciaRequestTest {

    private static TransferenciaRequest request(String origen, String destino, String monto, String descripcion) {
        return new TransferenciaRequest(origen, destino, monto == null ? null : new BigDecimal(monto), descripcion);
    }

    @ParameterizedTest
    @ValueSource(strings = {"1000", "1000.00", "250000", "5000000"})
    void validar_conMontoValido_noDebeLanzarExcepcion(String monto) {
        // Arrange
        TransferenciaRequest body = request("CTA-A", "CTA-B", monto, "Pago arriendo");

        // Act & Assert
        assertThatCode(body::validar).doesNotThrowAnyException();
    }

    @Test
    void validar_conDescripcionConTildesYSignos_noDebeLanzarExcepcion() {
        // Arrange
        TransferenciaRequest body = request("CTA-A", "CTA-B", "5000", "  Pago Ñandú, cuota 3-4.  ");

        // Act & Assert
        assertThatCode(body::validar).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @CsvSource(value = {
            "NULL, CTA-B",
            "'  ', CTA-B",
            "CTA-A, NULL",
            "CTA-A, ''"
    }, nullValues = "NULL")
    void validar_conCuentasFaltantes_debeLanzarSolicitudInvalida(String origen, String destino) {
        // Arrange
        TransferenciaRequest body = request(origen, destino, "1000", "Pago");

        // Act & Assert
        assertThatThrownBy(body::validar)
                .isInstanceOf(SolicitudInvalidaException.class)
                .hasMessageContaining("obligatorias");
    }

    @ParameterizedTest
    @CsvSource(value = {"NULL", "1000.50"}, nullValues = "NULL")
    void validar_conMontoNuloODecimal_debeLanzarSolicitudInvalida(String monto) {
        // Arrange
        TransferenciaRequest body = request("CTA-A", "CTA-B", monto, "Pago");

        // Act & Assert
        assertThatThrownBy(body::validar)
                .isInstanceOf(SolicitudInvalidaException.class)
                .hasMessageContaining("entero");
    }

    @ParameterizedTest
    @ValueSource(strings = {"999", "5000001"})
    void validar_conMontoFueraDeRango_debeLanzarSolicitudInvalida(String monto) {
        // Arrange
        TransferenciaRequest body = request("CTA-A", "CTA-B", monto, "Pago");

        // Act & Assert
        assertThatThrownBy(body::validar)
                .isInstanceOf(SolicitudInvalidaException.class)
                .hasMessageContaining("entre 1.000 y 5.000.000");
    }

    @Test
    void validar_conDescripcionNula_debeLanzarSolicitudInvalida() {
        // Arrange
        TransferenciaRequest body = request("CTA-A", "CTA-B", "1000", null);

        // Act & Assert
        assertThatThrownBy(body::validar)
                .isInstanceOf(SolicitudInvalidaException.class)
                .hasMessageContaining("obligatoria");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            "   ",
            "Descripción excesivamente larga de 41 car",
            "Pago @casa",
            "Pago #1"
    })
    void validar_conDescripcionInvalida_debeLanzarSolicitudInvalida(String descripcion) {
        // Arrange
        TransferenciaRequest body = request("CTA-A", "CTA-B", "1000", descripcion);

        // Act & Assert
        assertThatThrownBy(body::validar)
                .isInstanceOf(SolicitudInvalidaException.class);
    }
}
