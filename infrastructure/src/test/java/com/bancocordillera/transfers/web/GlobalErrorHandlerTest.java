package com.bancocordillera.transfers.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.bancocordillera.transfers.domain.exception.AccesoDenegadoException;
import com.bancocordillera.transfers.domain.exception.ConflictoIdempotenciaException;
import com.bancocordillera.transfers.domain.exception.CuentaNoEncontradaException;
import com.bancocordillera.transfers.domain.exception.MismaCuentaException;
import com.bancocordillera.transfers.domain.exception.OperacionCuentaNoPermitidaException;
import com.bancocordillera.transfers.domain.exception.SaldoInsuficienteException;
import com.bancocordillera.transfers.domain.exception.SolicitudInvalidaException;
import com.bancocordillera.transfers.domain.exception.TopeDiarioExcedidoException;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.core.codec.DecodingException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebInputException;
import reactor.test.StepVerifier;

@DisplayName("GlobalErrorHandler")
class GlobalErrorHandlerTest {

    private final GlobalErrorHandler handler = new GlobalErrorHandler();

    private static MockServerWebExchange nuevoExchange() {
        return MockServerWebExchange.from(MockServerHttpRequest.post("/api/v1/transferencias"));
    }

    static Stream<Arguments> mapeoExcepciones() {
        return Stream.of(
                Arguments.of(new SolicitudInvalidaException("monto inválido"), HttpStatus.BAD_REQUEST, "DATOS_INVALIDOS"),
                Arguments.of(new IllegalArgumentException("misma cuenta"), HttpStatus.BAD_REQUEST, "DATOS_INVALIDOS"),
                Arguments.of(new AccesoDenegadoException("sin acceso"), HttpStatus.FORBIDDEN, "ACCESO_DENEGADO"),
                Arguments.of(new ConflictoIdempotenciaException("K-1"), HttpStatus.CONFLICT, "IDEMPOTENCIA_CONFLICTO"),
                Arguments.of(new OperacionCuentaNoPermitidaException("CTA-1"),
                        HttpStatus.UNPROCESSABLE_CONTENT, "CUENTA_NO_HABILITADA"),
                Arguments.of(new MismaCuentaException(), HttpStatus.UNPROCESSABLE_CONTENT, "MISMA_CUENTA"),
                Arguments.of(new SaldoInsuficienteException("CTA-1"), HttpStatus.UNPROCESSABLE_CONTENT, "SALDO_INSUFICIENTE"),
                Arguments.of(new TopeDiarioExcedidoException("tope"), HttpStatus.UNPROCESSABLE_CONTENT, "TOPE_DIARIO_EXCEDIDO"),
                // Supuesto: cuenta inexistente se trata como ajena (403) para no revelar qué cuentas existen
                Arguments.of(new CuentaNoEncontradaException("CTA-X"), HttpStatus.FORBIDDEN, "ACCESO_DENEGADO"),
                Arguments.of(new ServerWebInputException("json roto"), HttpStatus.BAD_REQUEST, "DATOS_INVALIDOS"),
                Arguments.of(new DecodingException("monto no numérico"), HttpStatus.BAD_REQUEST, "DATOS_INVALIDOS"),
                Arguments.of(new ResponseStatusException(HttpStatus.NOT_FOUND), HttpStatus.NOT_FOUND, "RECURSO_NO_ENCONTRADO"),
                Arguments.of(new ResponseStatusException(HttpStatus.METHOD_NOT_ALLOWED),
                        HttpStatus.METHOD_NOT_ALLOWED, "SOLICITUD_NO_SOPORTADA"),
                Arguments.of(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE),
                        HttpStatus.INTERNAL_SERVER_ERROR, "ERROR_INTERNO"),
                Arguments.of(new RuntimeException("inesperado"), HttpStatus.INTERNAL_SERVER_ERROR, "ERROR_INTERNO")
        );
    }

    @ParameterizedTest(name = "{0} -> {1} {2}")
    @MethodSource("mapeoExcepciones")
    void handle_conExcepcion_debeResponderStatusYCodigoEsperados(
            Throwable excepcion, HttpStatus statusEsperado, String codigoEsperado) {
        // Arrange
        MockServerWebExchange exchange = nuevoExchange();

        // Act
        StepVerifier.create(handler.handle(exchange, excepcion)).verifyComplete();

        // Assert
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(statusEsperado);
        assertThat(exchange.getResponse().getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
        StepVerifier.create(exchange.getResponse().getBodyAsString())
                .assertNext(body -> assertThat(body).contains("\"codigo\":\"" + codigoEsperado + "\""))
                .verifyComplete();
    }

    @Test
    void handle_conMensajeConComillasYSaltos_debeEscaparJson() {
        // Arrange
        MockServerWebExchange exchange = nuevoExchange();
        SolicitudInvalidaException excepcion = new SolicitudInvalidaException("dato \"malo\"\ncon \\ barra");

        // Act
        StepVerifier.create(handler.handle(exchange, excepcion)).verifyComplete();

        // Assert
        StepVerifier.create(exchange.getResponse().getBodyAsString())
                .assertNext(body -> assertThat(body)
                        .isEqualTo("{\"codigo\":\"DATOS_INVALIDOS\",\"mensaje\":\"dato \\\"malo\\\" con \\\\ barra\"}"))
                .verifyComplete();
    }

    @Test
    void handle_conMensajeNulo_debeResponderMensajeVacio() {
        // Arrange
        MockServerWebExchange exchange = nuevoExchange();
        IllegalArgumentException excepcion = new IllegalArgumentException();

        // Act
        StepVerifier.create(handler.handle(exchange, excepcion)).verifyComplete();

        // Assert
        StepVerifier.create(exchange.getResponse().getBodyAsString())
                .assertNext(body -> assertThat(body).contains("\"mensaje\":\"\""))
                .verifyComplete();
    }

    @Test
    void handle_conRespuestaYaComprometida_debePropagarError() {
        // Arrange
        MockServerWebExchange exchange = nuevoExchange();
        StepVerifier.create(exchange.getResponse().setComplete()).verifyComplete();
        RuntimeException excepcion = new RuntimeException("tarde");

        // Act & Assert
        StepVerifier.create(handler.handle(exchange, excepcion))
                .expectErrorMatches(e -> e == excepcion)
                .verify();
    }
}
