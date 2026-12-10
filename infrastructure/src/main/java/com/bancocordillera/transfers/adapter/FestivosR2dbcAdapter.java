package com.bancocordillera.transfers.adapter;

import com.bancocordillera.transfers.application.port.FestivosPort;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * Festivos con caché en memoria: la tabla cambia una vez al año, pero se consulta en cada GET y POST.
 * El valor se reutiliza durante {@code transfers.festivos.cache-ttl}; los errores y los resultados
 * vacíos no se guardan en caché, así que el siguiente llamado vuelve a consultar.
 */
@Component
public class FestivosR2dbcAdapter implements FestivosPort {

    private final DatabaseClient databaseClient;
    private final Mono<Set<LocalDate>> festivosEnCache;

    public FestivosR2dbcAdapter(
            DatabaseClient databaseClient,
            @Value("${transfers.festivos.cache-ttl:PT1H}") Duration ttl
    ) {
        this.databaseClient = Objects.requireNonNull(databaseClient);
        this.festivosEnCache = consultar().cache(valor -> ttl, error -> Duration.ZERO, () -> Duration.ZERO);
    }

    @Override
    public Mono<Set<LocalDate>> obtenerFestivos() {
        return festivosEnCache;
    }

    private Mono<Set<LocalDate>> consultar() {
        return Mono.defer(() -> databaseClient.sql("SELECT fecha FROM festivos")
                .map((row, meta) -> row.get("fecha", LocalDate.class))
                .all()
                .collect(Collectors.toSet()));
    }
}
