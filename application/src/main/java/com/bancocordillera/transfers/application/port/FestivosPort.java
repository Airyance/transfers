package com.bancocordillera.transfers.application.port;

import java.time.LocalDate;
import java.util.Set;
import reactor.core.publisher.Mono;

public interface FestivosPort {

    Mono<Set<LocalDate>> obtenerFestivos();
}
