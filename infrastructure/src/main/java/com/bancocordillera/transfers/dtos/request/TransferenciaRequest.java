package com.bancocordillera.transfers.dtos.request;

import com.bancocordillera.transfers.domain.exception.SolicitudInvalidaException;

import java.math.BigDecimal;
import java.util.regex.Pattern;

public record TransferenciaRequest(
        String cuentaOrigenId,
        String cuentaDestinoId,
        BigDecimal monto,
        String descripcion
) {
    private static final BigDecimal MONTO_MINIMO = BigDecimal.valueOf(1_000L);
    private static final BigDecimal MONTO_MAXIMO = BigDecimal.valueOf(5_000_000L);
    private static final Pattern DESCRIPCION_VALIDA =
            Pattern.compile("^[\\p{L}\\p{N} .,-]{1,40}$");

    public void validar() {
        if (cuentaOrigenId == null || cuentaOrigenId.isBlank()
                || cuentaDestinoId == null || cuentaDestinoId.isBlank()) {
            throw new SolicitudInvalidaException("Las cuentas de origen y destino son obligatorias.");
        }
        if (monto == null || monto.stripTrailingZeros().scale() > 0) {
            throw new SolicitudInvalidaException("El monto debe ser un valor entero en pesos.");
        }
        if (monto.compareTo(MONTO_MINIMO) < 0 || monto.compareTo(MONTO_MAXIMO) > 0) {
            throw new SolicitudInvalidaException("El monto debe estar entre 1.000 y 5.000.000.");
        }
        if (descripcion == null) {
            throw new SolicitudInvalidaException("La descripción es obligatoria.");
        }
        String descTrim = descripcion.trim();
        if (descTrim.isEmpty() || descTrim.length() > 40 || !DESCRIPCION_VALIDA.matcher(descTrim).matches()) {
            throw new SolicitudInvalidaException(
                    "La descripción debe tener hasta 40 caracteres y solo letras, números, espacios y . , -"
            );
        }
    }
}
