package com.bancocordillera.transfers.dtos.response;

import java.time.LocalDate;

/** Montos como enteros en pesos colombianos (contrato 4.2). */
public record TransferenciaResponse(
        String id,
        String estado,
        LocalDate fechaContable,
        long monto,
        long saldoDisponibleOrigen
) {}
