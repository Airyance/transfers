package com.bancocordillera.transfers.support;

import java.util.UUID;
import org.springframework.test.context.DynamicPropertyRegistry;

/** Registra una base H2 en memoria propia para una clase de pruebas de integración. */
public final class H2Aislada {

    private H2Aislada() {
    }

    public static void registrar(DynamicPropertyRegistry registry) {
        String nombre = "transfers_it_" + UUID.randomUUID().toString().replace("-", "");
        String opciones = ";DB_CLOSE_DELAY=-1;MODE=PostgreSQL;LOCK_TIMEOUT=10000";
        registry.add("spring.r2dbc.url", () -> "r2dbc:h2:mem:///" + nombre + opciones);
        registry.add("spring.liquibase.url", () -> "jdbc:h2:mem:" + nombre + opciones);
    }
}
