package com.bancocordillera.transfers.application.port;

import reactor.core.publisher.Mono;

/**
 * Ejecuta una operación reactiva dentro de una transacción: o se confirman todos sus cambios o ninguno.
 * La implementación vive en infraestructura, para que los casos de uso no dependan de Spring.
 */
public interface EjecutorTransaccional {

    <T> Mono<T> enTransaccion(Mono<T> operacion);
}
