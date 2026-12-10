package com.bancocordillera.transfers.domain.model;

import java.time.Instant;
import java.util.Objects;

/**
 * Registro de idempotencia: una intención de transferencia (clave + cliente), la huella del contenido
 * de la solicitud y el comprobante que se respondió la primera vez.
 */
public record IdempotenciaTransferencia(
        String idempotencyKey,
        String clienteId,
        String requestHash,
        ComprobanteTransferencia comprobante,
        Instant creadoEnUtc
) {
    public IdempotenciaTransferencia {
        Objects.requireNonNull(idempotencyKey, "La clave de idempotencia es obligatoria");
        Objects.requireNonNull(clienteId, "El clienteId es obligatorio");
        Objects.requireNonNull(requestHash, "El hash de la solicitud es obligatorio");
        Objects.requireNonNull(comprobante, "El comprobante es obligatorio");
        Objects.requireNonNull(creadoEnUtc, "La fecha de creación UTC es obligatoria");

        if (idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("La clave de idempotencia no puede estar vacía");
        }
    }

    public boolean coincideConHash(String hashEntrante) {
        return requestHash.equals(hashEntrante);
    }
}
