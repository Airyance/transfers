package com.bancocordillera.transfers.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.test.StepVerifier;

@ExtendWith(OutputCaptureExtension.class)
@DisplayName("RegistroAccesoFilter")
class RegistroAccesoFilterTest {

    private final RegistroAccesoFilter filtro = new RegistroAccesoFilter();

    @Test
    void filter_alCompletarRespuesta_debeRegistrarMetodoRutaStatusDuracionYCliente(CapturedOutput salida) {
        // Arrange
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/v1/transferencias").header("X-Cliente-Id", "CLI-0007"));
        WebFilterChain cadena = ex -> {
            ex.getResponse().setStatusCode(HttpStatus.CREATED);
            return ex.getResponse().setComplete();
        };

        // Act
        StepVerifier.create(filtro.filter(exchange, cadena)).verifyComplete();

        // Assert
        assertThat(salida.getOut())
                .contains("api metodo=POST ruta=/api/v1/transferencias status=201 dur_ms=")
                .contains("cliente=CLI-0007");
    }

    @Test
    void filter_sinEncabezadoDeCliente_debeRegistrarGuion(CapturedOutput salida) {
        // Arrange
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/x"));
        WebFilterChain cadena = ex -> ex.getResponse().setComplete();

        // Act
        StepVerifier.create(filtro.filter(exchange, cadena)).verifyComplete();

        // Assert
        assertThat(salida.getOut()).contains("ruta=/api/v1/x status=200").contains("cliente=-");
    }

    @ParameterizedTest
    @CsvSource(value = {
            "CLI-0007, CLI-0007",
            "'CLI-1\nFALSO status=500', CLI-1_FALSO_status_500",
            "'   ', -",
            "NULL, -"
    }, nullValues = "NULL")
    void sanear_conValoresDelCliente_debeEvitarInyeccionEnLogs(String entrada, String esperado) {
        // Arrange: valor provisto por el parámetro

        // Act
        String resultado = RegistroAccesoFilter.sanear(entrada);

        // Assert
        assertThat(resultado).isEqualTo(esperado);
    }

    @Test
    void sanear_conValorMuyLargo_debeTruncar() {
        // Arrange
        String largo = "A".repeat(200);

        // Act
        String resultado = RegistroAccesoFilter.sanear(largo);

        // Assert
        assertThat(resultado).hasSize(80);
    }
}
