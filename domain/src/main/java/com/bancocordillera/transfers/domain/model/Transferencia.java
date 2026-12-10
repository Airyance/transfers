package com.bancocordillera.transfers.domain.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;

public record Transferencia(
        String id,
        String cuentaOrigenId,
        String cuentaDestinoId,
        BigDecimal monto,
        String descripcion,
        Instant fechaHoraUtc,
        LocalDate fechaContable,
        EstadoTransferencia estado
) {
    public enum EstadoTransferencia {
        COMPLETADA,
        RECHAZADA
    }

    public Transferencia {
        Objects.requireNonNull(id, "El id de la transferencia es obligatorio");
        Objects.requireNonNull(cuentaOrigenId, "La cuenta origen es obligatoria");
        Objects.requireNonNull(cuentaDestinoId, "La cuenta destino es obligatoria");
        Objects.requireNonNull(monto, "El monto es obligatorio");
        Objects.requireNonNull(fechaHoraUtc, "La fecha/hora UTC es obligatoria");
        Objects.requireNonNull(fechaContable, "La fecha contable es obligatoria");
        Objects.requireNonNull(estado, "El estado de la transferencia es obligatorio");

        if (cuentaOrigenId.equals(cuentaDestinoId)) {
            throw new IllegalArgumentException("La cuenta origen y destino no pueden ser la misma");
        }
        if (monto.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("El monto de la transferencia debe ser mayor que cero");
        }
        if (descripcion != null && descripcion.isBlank()) {
            throw new IllegalArgumentException("La descripción no puede estar vacía");
        }
    }

    public static Transferencia crearCompletada(
            String id,
            String cuentaOrigenId,
            String cuentaDestinoId,
            BigDecimal monto,
            String descripcion,
            Instant fechaHoraUtc,
            LocalDate fechaContable
    ) {
        String descripcionLimpia = descripcion == null ? "" : descripcion.trim();
        return new Transferencia(
                id,
                cuentaOrigenId,
                cuentaDestinoId,
                monto,
                descripcionLimpia,
                fechaHoraUtc,
                fechaContable,
                EstadoTransferencia.COMPLETADA
        );
    }
}
