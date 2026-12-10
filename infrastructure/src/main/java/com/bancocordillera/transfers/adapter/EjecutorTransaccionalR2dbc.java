package com.bancocordillera.transfers.adapter;

import com.bancocordillera.transfers.application.port.EjecutorTransaccional;
import java.util.Objects;
import org.springframework.stereotype.Component;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;

/** Implementa la frontera transaccional de los casos de uso con el {@link TransactionalOperator} de R2DBC. */
@Component
public class EjecutorTransaccionalR2dbc implements EjecutorTransaccional {

    private final TransactionalOperator transactionalOperator;

    public EjecutorTransaccionalR2dbc(TransactionalOperator transactionalOperator) {
        this.transactionalOperator = Objects.requireNonNull(transactionalOperator);
    }

    @Override
    public <T> Mono<T> enTransaccion(Mono<T> operacion) {
        return transactionalOperator.transactional(operacion);
    }
}
