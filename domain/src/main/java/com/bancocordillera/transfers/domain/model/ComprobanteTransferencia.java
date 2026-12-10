package com.bancocordillera.transfers.domain.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;

/**
 * Resultado de una transferencia aplicada, tal como se entrega al cliente.
 * Se guarda con el registro de idempotencia para devolver exactamente la misma respuesta en un reintento.
 */
public record ComprobanteTransferencia(
        String transferenciaId,
        LocalDate fechaContable,
        BigDecimal monto,
        BigDecimal saldoDisponibleOrigen
) {
    public ComprobanteTransferencia {
        Objects.requireNonNull(transferenciaId, "El id de la transferencia es obligatorio");
        Objects.requireNonNull(fechaContable, "La fecha contable es obligatoria");
        Objects.requireNonNull(monto, "El monto es obligatorio");
        Objects.requireNonNull(saldoDisponibleOrigen, "El saldo disponible de origen es obligatorio");
    }
}
