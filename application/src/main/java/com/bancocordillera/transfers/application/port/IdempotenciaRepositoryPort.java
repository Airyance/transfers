package com.bancocordillera.transfers.application.port;

import com.bancocordillera.transfers.domain.model.IdempotenciaTransferencia;
import reactor.core.publisher.Mono;

public interface IdempotenciaRepositoryPort {

    Mono<IdempotenciaTransferencia> buscarPorClaveYCliente(String idempotencyKey, String clienteId);

    /**
     * Guarda el registro. Si ya existe uno con la misma clave y cliente, emite
     * {@link ClaveIdempotenciaDuplicadaException}.
     */
    Mono<IdempotenciaTransferencia> guardar(IdempotenciaTransferencia registro);
}
