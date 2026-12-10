package com.bancocordillera.transfers.application.port;

/**
 * Error que emite {@link IdempotenciaRepositoryPort#guardar} cuando ya existe un registro con la misma
 * clave para el mismo cliente (dos solicitudes simultáneas con la misma Idempotency-Key).
 */
public class ClaveIdempotenciaDuplicadaException extends RuntimeException {

    public ClaveIdempotenciaDuplicadaException(String idempotencyKey, Throwable causa) {
        super("Ya existe un registro de idempotencia para la clave " + idempotencyKey, causa);
    }
}
