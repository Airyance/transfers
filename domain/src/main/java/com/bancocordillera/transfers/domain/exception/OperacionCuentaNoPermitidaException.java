package com.bancocordillera.transfers.domain.exception;

import java.util.Locale;
import java.util.Objects;

/** La cuenta origen o destino no está habilitada (por ejemplo, BLOQUEADA). */
public class OperacionCuentaNoPermitidaException extends ExcepcionDominio {

    public enum RolCuenta { ORIGEN, DESTINO }

    private final RolCuenta rol;

    public OperacionCuentaNoPermitidaException(RolCuenta rol, String cuentaId) {
        super("CUENTA_NO_PERMITIDA",
                "La cuenta " + Objects.requireNonNull(rol).name().toLowerCase(Locale.ROOT) + " " + cuentaId + " no está activa");
        this.rol = rol;
    }

    public RolCuenta rol() {
        return rol;
    }
}
