package com.bancocordillera.transfers.web;

import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Log de acceso: una línea por solicitud con método, ruta, status, duración y cliente.
 *
 * <p>Se registra justo antes de confirmar la respuesta, así incluye también las respuestas de
 * error escritas por {@link GlobalErrorHandler}. Nunca registra cuerpos, números de cuenta,
 * saldos ni montos. Los valores que vienen del cliente se sanean para evitar inyección en logs.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RegistroAccesoFilter implements WebFilter {

    private static final Logger log = LoggerFactory.getLogger(RegistroAccesoFilter.class);
    private static final int LARGO_MAXIMO = 80;

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        long inicio = System.nanoTime();
        exchange.getResponse().beforeCommit(() -> {
            registrar(exchange, inicio);
            return Mono.empty();
        });
        return chain.filter(exchange);
    }

    private void registrar(ServerWebExchange exchange, long inicio) {
        long duracionMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - inicio);
        HttpStatusCode status = exchange.getResponse().getStatusCode();
        log.info("api metodo={} ruta={} status={} dur_ms={} cliente={}",
                exchange.getRequest().getMethod().name(),
                sanear(exchange.getRequest().getPath().value()),
                status != null ? status.value() : 200,
                duracionMs,
                sanear(exchange.getRequest().getHeaders().getFirst("X-Cliente-Id")));
    }

    static String sanear(String valor) {
        if (valor == null || valor.isBlank()) {
            return "-";
        }
        String limpio = valor.replaceAll("[^A-Za-z0-9/_\\-.]", "_");
        return limpio.length() > LARGO_MAXIMO ? limpio.substring(0, LARGO_MAXIMO) : limpio;
    }
}
