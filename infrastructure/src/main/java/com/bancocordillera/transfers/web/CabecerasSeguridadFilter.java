package com.bancocordillera.transfers.web;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Cabeceras de protección para todas las respuestas de la API (éxitos y errores).
 *
 * <ul>
 *   <li>{@code Cache-Control: no-store} y {@code Pragma: no-cache}: el navegador y los proxies no guardan
 *       saldos, topes ni comprobantes (requisito: "el navegador no guarda números, saldos ni montos").</li>
 *   <li>{@code X-Content-Type-Options: nosniff}: el navegador no reinterpreta el JSON como otro tipo.</li>
 * </ul>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class CabecerasSeguridadFilter implements WebFilter {

    static final String PREFIJO_API = "/api/";

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        if (exchange.getRequest().getPath().value().startsWith(PREFIJO_API)) {
            HttpHeaders cabeceras = exchange.getResponse().getHeaders();
            cabeceras.setCacheControl("no-store");
            cabeceras.setPragma("no-cache");
            cabeceras.set("X-Content-Type-Options", "nosniff");
        }
        return chain.filter(exchange);
    }
}
