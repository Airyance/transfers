package com.bancocordillera.transfers.domain.exception;

/**
 * La cuenta origen no está habilitada para debitar (estado BLOQUEADA).
 *
 * <p>Según el contrato (422 CUENTA_NO_HABILITADA "la cuenta origen está BLOQUEADA") y el glosario
 * ("Cuenta BLOQUEADA: no puede debitarse"), el bloqueo solo restringe débitos: una cuenta destino
 * bloqueada sí recibe el crédito. Ver supuesto S-04 en DECISIONES.md.
 */
public class OperacionCuentaNoPermitidaException extends ExcepcionDominio {

    public OperacionCuentaNoPermitidaException(String cuentaOrigenId) {
        super("CUENTA_NO_PERMITIDA", "La cuenta origen " + cuentaOrigenId + " no está activa");
    }
}
