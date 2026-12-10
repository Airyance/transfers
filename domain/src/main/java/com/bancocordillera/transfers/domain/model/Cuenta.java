package com.bancocordillera.transfers.domain.model;

import java.math.BigDecimal;
import java.util.Objects;

public record Cuenta(
        String id,
        String clienteId,
        String tipo,
        String alias,
        String numeroCuenta,
        BigDecimal saldoDisponible,
        EstadoCuenta estado
) {
    public enum EstadoCuenta {
        ACTIVA,
        BLOQUEADA
    }

    public Cuenta {
        Objects.requireNonNull(id, "El id de la cuenta es obligatorio");
        Objects.requireNonNull(clienteId, "El clienteId es obligatorio");
        Objects.requireNonNull(numeroCuenta, "El número de cuenta es obligatorio");
        Objects.requireNonNull(saldoDisponible, "El saldo disponible es obligatorio");
        Objects.requireNonNull(estado, "El estado de la cuenta es obligatorio");

        if (saldoDisponible.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("El saldo disponible no puede ser negativo");
        }
    }

    public String numeroEnmascarado() {
        if (numeroCuenta.length() <= 4) {
            return "••••" + numeroCuenta;
        }
        String ultimosCuatro = numeroCuenta.substring(numeroCuenta.length() - 4);
        return "••••" + ultimosCuatro;
    }

    /** Solo una cuenta ACTIVA puede debitarse ("Cuenta BLOQUEADA: no puede debitarse"). */
    public Cuenta debitar(BigDecimal monto) {
        validarMonto(monto);
        if (estado != EstadoCuenta.ACTIVA) {
            throw new IllegalStateException("La cuenta " + id + " no está activa");
        }
        if (saldoDisponible.compareTo(monto) < 0) {
            throw new IllegalStateException("Saldo insuficiente en la cuenta " + id);
        }
        return new Cuenta(
                id,
                clienteId,
                tipo,
                alias,
                numeroCuenta,
                saldoDisponible.subtract(monto),
                estado
        );
    }

    /** El bloqueo solo restringe débitos: una cuenta BLOQUEADA sí puede recibir créditos. */
    public Cuenta acreditar(BigDecimal monto) {
        validarMonto(monto);
        return new Cuenta(
                id,
                clienteId,
                tipo,
                alias,
                numeroCuenta,
                saldoDisponible.add(monto),
                estado
        );
    }

    private static void validarMonto(BigDecimal monto) {
        if (monto == null || monto.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("El monto debe ser mayor que cero");
        }
    }
}
