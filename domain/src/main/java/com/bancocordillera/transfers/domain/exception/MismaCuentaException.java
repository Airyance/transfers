package com.bancocordillera.transfers.domain.exception;

public class MismaCuentaException extends ExcepcionDominio {
    public MismaCuentaException() {
        super("MISMA_CUENTA", "La cuenta de origen y destino no pueden ser la misma.");
    }
}
