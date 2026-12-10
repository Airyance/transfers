package com.bancocordillera.transfers.application.port;

import com.bancocordillera.transfers.domain.model.Transferencia;
import java.math.BigDecimal;
import java.time.LocalDate;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public interface TransferenciaRepositoryPort {

    Mono<Transferencia> guardar(Transferencia transferencia);

    Mono<BigDecimal> consultarMontoAcumuladoDia(String cuentaOrigenId, LocalDate fechaContable);
}
