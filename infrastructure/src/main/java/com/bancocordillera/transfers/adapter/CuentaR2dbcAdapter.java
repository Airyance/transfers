package com.bancocordillera.transfers.adapter;

import com.bancocordillera.transfers.application.port.CuentaRepositoryPort;
import com.bancocordillera.transfers.domain.model.Cuenta;
import io.r2dbc.spi.Row;
import java.math.BigDecimal;
import java.util.Objects;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Component
public class CuentaR2dbcAdapter implements CuentaRepositoryPort {

    private static final String COLUMNAS =
            "id, cliente_id, tipo, alias, numero_cuenta, saldo_disponible, estado";

    private final DatabaseClient databaseClient;

    public CuentaR2dbcAdapter(DatabaseClient databaseClient) {
        this.databaseClient = Objects.requireNonNull(databaseClient);
    }

    @Override
    public Flux<Cuenta> buscarPorClienteId(String clienteId) {
        return databaseClient.sql("SELECT " + COLUMNAS + " FROM cuentas WHERE cliente_id = :clienteId ORDER BY id")
                .bind("clienteId", clienteId)
                .map((row, meta) -> mapearCuenta(row))
                .all();
    }

    @Override
    public Mono<Cuenta> bloquearPorId(String cuentaId) {
        return databaseClient.sql("SELECT " + COLUMNAS + " FROM cuentas WHERE id = :id FOR UPDATE")
                .bind("id", cuentaId)
                .map((row, meta) -> mapearCuenta(row))
                .one();
    }

    @Override
    public Mono<Boolean> debitar(String cuentaId, BigDecimal monto) {
        return databaseClient.sql("""
                        UPDATE cuentas
                        SET saldo_disponible = saldo_disponible - :monto
                        WHERE id = :id
                          AND estado = 'ACTIVA'
                          AND saldo_disponible >= :monto
                        """)
                .bind("monto", monto)
                .bind("id", cuentaId)
                .fetch()
                .rowsUpdated()
                .map(filas -> filas > 0);
    }

    @Override
    public Mono<Boolean> acreditar(String cuentaId, BigDecimal monto) {
        return databaseClient.sql("""
                        UPDATE cuentas
                        SET saldo_disponible = saldo_disponible + :monto
                        WHERE id = :id
                          AND estado = 'ACTIVA'
                        """)
                .bind("monto", monto)
                .bind("id", cuentaId)
                .fetch()
                .rowsUpdated()
                .map(filas -> filas > 0);
    }

    private Cuenta mapearCuenta(Row row) {
        return new Cuenta(
                row.get("id", String.class),
                row.get("cliente_id", String.class),
                row.get("tipo", String.class),
                row.get("alias", String.class),
                row.get("numero_cuenta", String.class),
                row.get("saldo_disponible", BigDecimal.class),
                Cuenta.EstadoCuenta.valueOf(row.get("estado", String.class))
        );
    }
}
