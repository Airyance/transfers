package com.bancocordillera.transfers.domain.exception;

public class TopeDiarioExcedidoException extends ExcepcionDominio {
    public TopeDiarioExcedidoException(String mensaje) {
        super("TOPE_DIARIO_EXCEDIDO", mensaje);
    }
}
