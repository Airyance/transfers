package com.bancocordillera.transfers.domain.exception;

public class ExcepcionDominio extends RuntimeException {
    private final String codigo;

    public ExcepcionDominio(String codigo, String mensaje) {
        super(mensaje);
        this.codigo = codigo;
    }

    public String codigo() {
        return codigo;
    }
}
