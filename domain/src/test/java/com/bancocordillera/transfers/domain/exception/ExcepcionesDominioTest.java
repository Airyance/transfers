package com.bancocordillera.transfers.domain.exception;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

@DisplayName("Excepciones de dominio")
class ExcepcionesDominioTest {

    static Stream<Arguments> excepciones() {
        return Stream.of(
                Arguments.of(new AccesoDenegadoException("sin acceso"), "ACCESO_DENEGADO", "sin acceso"),
                Arguments.of(new ConflictoIdempotenciaException("K-1"), "CONFLICTO_IDEMPOTENCIA", "K-1"),
                Arguments.of(new CuentaNoEncontradaException("CTA-X"), "CUENTA_NO_ENCONTRADA", "CTA-X"),
                Arguments.of(new OperacionCuentaNoPermitidaException("CTA-1"), "CUENTA_NO_PERMITIDA", "cuenta origen CTA-1"),
                Arguments.of(new SaldoInsuficienteException("CTA-Y"), "SALDO_INSUFICIENTE", "CTA-Y"),
                Arguments.of(new SolicitudInvalidaException("dato malo"), "DATOS_INVALIDOS", "dato malo"),
                Arguments.of(new TopeDiarioExcedidoException("tope"), "TOPE_DIARIO_EXCEDIDO", "tope"),
                Arguments.of(new MismaCuentaException(), "MISMA_CUENTA", "misma")
        );
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("excepciones")
    void excepcion_alCrearse_debeExponerCodigoYMensaje(
            ExcepcionDominio excepcion, String codigoEsperado, String fragmentoMensaje) {
        // Arrange: la excepción se construye en el proveedor de argumentos

        // Act
        String codigo = excepcion.codigo();
        String mensaje = excepcion.getMessage();

        // Assert
        assertThat(codigo).isEqualTo(codigoEsperado);
        assertThat(mensaje).contains(fragmentoMensaje);
        assertThat(excepcion).isInstanceOf(RuntimeException.class);
    }
}
