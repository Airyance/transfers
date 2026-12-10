package com.bancocordillera.transfers.dtos.response;

import java.time.LocalDate;

/** Montos como enteros en pesos colombianos (contrato 4.2). Solo expone el número enmascarado. */
public record CuentaResponse(
        String id,
        String tipo,
        String alias,
        String numeroEnmascarado,
        String estado,
        long saldoDisponible,
        LocalDate fechaContable,
        long topeDisponible
) {}
