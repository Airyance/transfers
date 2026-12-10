package com.bancocordillera.transfers.adapter;

import com.bancocordillera.transfers.application.port.ClaveIdempotenciaDuplicadaException;
import com.bancocordillera.transfers.application.port.IdempotenciaRepositoryPort;
import com.bancocordillera.transfers.domain.model.ComprobanteTransferencia;
import com.bancocordillera.transfers.domain.model.IdempotenciaTransferencia;
import io.r2dbc.spi.Row;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

/**
 * Persiste los registros de idempotencia. El comprobante se guarda como JSON en {@code response_body}
 * y el status de la respuesta original (siempre 201 en este corte) en {@code response_status}.
 */
@Component
public class IdempotenciaR2dbcAdapter implements IdempotenciaRepositoryPort {

    private static final int STATUS_CREADO = 201;

    private final DatabaseClient databaseClient;
    private final ObjectMapper objectMapper;

    public IdempotenciaR2dbcAdapter(DatabaseClient databaseClient, ObjectMapper objectMapper) {
        this.databaseClient = Objects.requireNonNull(databaseClient);
        this.objectMapper = Objects.requireNonNull(objectMapper);
    }

    @Override
    public Mono<IdempotenciaTransferencia> buscarPorClaveYCliente(String idempotencyKey, String clienteId) {
        return databaseClient.sql("""
                        SELECT idempotency_key, cliente_id, request_hash, response_body, creado_en_utc
                        FROM idempotencia
                        WHERE idempotency_key = :clave AND cliente_id = :clienteId
                        """)
                .bind("clave", idempotencyKey)
                .bind("clienteId", clienteId)
                .map((row, meta) -> mapearIdempotencia(row))
                .one();
    }

    @Override
    public Mono<IdempotenciaTransferencia> guardar(IdempotenciaTransferencia registro) {
        return Mono.defer(() -> databaseClient.sql("""
                                INSERT INTO idempotencia (
                                    idempotency_key, cliente_id, request_hash,
                                    response_status, response_body, creado_en_utc
                                ) VALUES (
                                    :clave, :clienteId, :hash,
                                    :status, :body, :creadoEnUtc
                                )
                                """)
                        .bind("clave", registro.idempotencyKey())
                        .bind("clienteId", registro.clienteId())
                        .bind("hash", registro.requestHash())
                        .bind("status", STATUS_CREADO)
                        .bind("body", objectMapper.writeValueAsString(registro.comprobante()))
                        .bind("creadoEnUtc", registro.creadoEnUtc().atOffset(ZoneOffset.UTC))
                        .fetch()
                        .rowsUpdated())
                .onErrorMap(DataIntegrityViolationException.class,
                        e -> new ClaveIdempotenciaDuplicadaException(registro.idempotencyKey(), e))
                .thenReturn(registro);
    }

    private IdempotenciaTransferencia mapearIdempotencia(Row row) {
        OffsetDateTime creado = row.get("creado_en_utc", OffsetDateTime.class);
        Instant creadoEnUtc = creado != null ? creado.toInstant() : row.get("creado_en_utc", Instant.class);

        return new IdempotenciaTransferencia(
                row.get("idempotency_key", String.class),
                row.get("cliente_id", String.class),
                row.get("request_hash", String.class),
                objectMapper.readValue(row.get("response_body", String.class), ComprobanteTransferencia.class),
                creadoEnUtc
        );
    }
}
