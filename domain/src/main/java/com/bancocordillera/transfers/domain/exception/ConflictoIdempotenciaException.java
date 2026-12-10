package com.bancocordillera.transfers.domain.exception;

public class ConflictoIdempotenciaException extends ExcepcionDominio {
    public ConflictoIdempotenciaException(String idempotencyKey) {
        super(
                "CONFLICTO_IDEMPOTENCIA",
                "La clave de idempotencia ya fue utilizada con un contenido distinto: " + idempotencyKey
        );
    }
}
