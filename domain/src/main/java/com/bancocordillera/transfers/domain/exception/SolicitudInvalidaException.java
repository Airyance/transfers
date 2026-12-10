package com.bancocordillera.transfers.domain.exception;

public class SolicitudInvalidaException extends ExcepcionDominio {
    public SolicitudInvalidaException(String mensaje) {
        super("DATOS_INVALIDOS", mensaje);
    }
}
