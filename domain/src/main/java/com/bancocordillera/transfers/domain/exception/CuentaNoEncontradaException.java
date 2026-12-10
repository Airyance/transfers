package com.bancocordillera.transfers.domain.exception;

public class CuentaNoEncontradaException extends ExcepcionDominio {
    public CuentaNoEncontradaException(String cuentaId) {
        super("CUENTA_NO_ENCONTRADA", "No se encontró la cuenta con id: " + cuentaId);
    }
}
