package com.bancocordillera.transfers.adapter;

import com.bancocordillera.transfers.application.port.TransferenciaRepositoryPort;
import com.bancocordillera.transfers.domain.model.Transferencia;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;

@Component
public class TransferenciaR2dbcAdapter implements TransferenciaRepositoryPort {

    private final DatabaseClient databaseClient;

    public TransferenciaR2dbcAdapter(DatabaseClient databaseClient) {
        this.databaseClient = Objects.requireNonNull(databaseClient);
    }

    @Override
    public Mono<Transferencia> guardar(Transferencia transferencia) {
        return databaseClient.sql("""
                        INSERT INTO transferencias (
                            id, cuenta_origen_id, cuenta_destino_id, monto,
                            descripcion, fecha_hora_utc, fecha_contable, estado
                        ) VALUES (
                            :id, :origenId, :destinoId, :monto,
                            :descripcion, :fechaHoraUtc, :fechaContable, :estado
                        )
                        """)
                .bind("id", transferencia.id())
                .bind("origenId", transferencia.cuentaOrigenId())
                .bind("destinoId", transferencia.cuentaDestinoId())
                .bind("monto", transferencia.monto())
                .bind("descripcion", transferencia.descripcion() == null ? "" : transferencia.descripcion())
                .bind("fechaHoraUtc", transferencia.fechaHoraUtc().atOffset(java.time.ZoneOffset.UTC))
                .bind("fechaContable", transferencia.fechaContable())
                .bind("estado", transferencia.estado().name())
                .fetch()
                .rowsUpdated()
                .thenReturn(transferencia);
    }

    @Override
    public Mono<BigDecimal> consultarMontoAcumuladoDia(String cuentaOrigenId, LocalDate fechaContable) {
        return databaseClient.sql("""
                        SELECT COALESCE(SUM(monto), 0) AS total
                        FROM transferencias
                        WHERE cuenta_origen_id = :origenId
                          AND fecha_contable = :fechaContable
                          AND estado = 'COMPLETADA'
                        """)
                .bind("origenId", cuentaOrigenId)
                .bind("fechaContable", fechaContable)
                .map((row, meta) -> row.get("total", BigDecimal.class))
                .one()
                .defaultIfEmpty(BigDecimal.ZERO);
    }

}

