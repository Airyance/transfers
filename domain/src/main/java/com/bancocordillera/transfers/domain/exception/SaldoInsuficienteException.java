package com.bancocordillera.transfers.domain.exception;

public class SaldoInsuficienteException extends ExcepcionDominio {
    public SaldoInsuficienteException(String cuentaId) {
        super("SALDO_INSUFICIENTE", "Saldo insuficiente en la cuenta: " + cuentaId);
    }
}
