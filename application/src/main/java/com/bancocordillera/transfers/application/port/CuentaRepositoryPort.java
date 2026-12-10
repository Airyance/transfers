package com.bancocordillera.transfers.application.port;

import com.bancocordillera.transfers.domain.model.Cuenta;
import java.math.BigDecimal;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public interface CuentaRepositoryPort {

    Flux<Cuenta> buscarPorClienteId(String clienteId);

    /**
     * Lee la cuenta y bloquea su fila hasta el fin de la transacción en curso
     * (SELECT ... FOR UPDATE). Debe invocarse dentro de una transacción para
     * serializar las transferencias concurrentes sobre la misma cuenta.
     */
    Mono<Cuenta> bloquearPorId(String cuentaId);

    /**
     * Débito condicional y atómico en base de datos: solo aplica si la cuenta está
     * ACTIVA y su saldo cubre el monto. Emite {@code false} si no se aplicó.
     */
    Mono<Boolean> debitar(String cuentaId, BigDecimal monto);

    /**
     * Crédito atómico en base de datos: solo aplica si la cuenta está ACTIVA.
     * Emite {@code false} si no se aplicó.
     */
    Mono<Boolean> acreditar(String cuentaId, BigDecimal monto);
}
