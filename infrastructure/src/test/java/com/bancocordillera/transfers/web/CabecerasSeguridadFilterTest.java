package com.bancocordillera.transfers.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.test.StepVerifier;

@DisplayName("CabecerasSeguridadFilter")
class CabecerasSeguridadFilterTest {

    private final CabecerasSeguridadFilter filtro = new CabecerasSeguridadFilter();
    private final WebFilterChain cadena = ex -> ex.getResponse().setComplete();

    @Test
    void filter_enRutaDeLaApi_debeImpedirCacheYSniffing() {
        // Arrange
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/clientes/CLI-0007/cuentas"));

        // Act
        StepVerifier.create(filtro.filter(exchange, cadena)).verifyComplete();

        // Assert
        HttpHeaders cabeceras = exchange.getResponse().getHeaders();
        assertThat(cabeceras.getCacheControl()).isEqualTo("no-store");
        assertThat(cabeceras.getPragma()).isEqualTo("no-cache");
        assertThat(cabeceras.getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
    }

    @Test
    void filter_fueraDeLaApi_noDebeAgregarCabeceras() {
        // Arrange
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/favicon.ico"));

        // Act
        StepVerifier.create(filtro.filter(exchange, cadena)).verifyComplete();

        // Assert
        assertThat(exchange.getResponse().getHeaders().getCacheControl()).isNull();
    }
}
