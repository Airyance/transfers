package com.bancocordillera.transfers.config;

import com.bancocordillera.transfers.application.port.CuentaRepositoryPort;
import com.bancocordillera.transfers.application.port.EjecutorTransaccional;
import com.bancocordillera.transfers.application.port.FestivosPort;
import com.bancocordillera.transfers.application.port.IdempotenciaRepositoryPort;
import com.bancocordillera.transfers.application.port.TransferenciaRepositoryPort;
import com.bancocordillera.transfers.application.usecase.ConsultarCuentasUseCase;
import com.bancocordillera.transfers.application.usecase.RealizarTransferenciaUseCase;
import java.math.BigDecimal;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.ReactiveTransactionManager;
import org.springframework.transaction.reactive.TransactionalOperator;

@Configuration
public class UseCaseConfig {

    /** Reloj del sistema en UTC. Las pruebas lo reemplazan por un reloj fijo para controlar la fecha contable. */
    @Bean
    public Clock reloj() {
        return Clock.systemUTC();
    }

    @Bean
    public TransactionalOperator transactionalOperator(ReactiveTransactionManager transactionManager) {
        return TransactionalOperator.create(transactionManager);
    }

    @Bean
    public ConsultarCuentasUseCase consultarCuentasUseCase(
            CuentaRepositoryPort cuentaRepositoryPort,
            TransferenciaRepositoryPort transferenciaRepositoryPort,
            FestivosPort festivosPort,
            @Value("${transfers.tope-diario:10000000}") BigDecimal topeDiario,
            Clock reloj
    ) {
        return new ConsultarCuentasUseCase(
                cuentaRepositoryPort, transferenciaRepositoryPort, festivosPort, topeDiario, reloj);
    }

    @Bean
    public RealizarTransferenciaUseCase realizarTransferenciaUseCase(
            CuentaRepositoryPort cuentaRepositoryPort,
            TransferenciaRepositoryPort transferenciaRepositoryPort,
            FestivosPort festivosPort,
            IdempotenciaRepositoryPort idempotenciaRepositoryPort,
            EjecutorTransaccional ejecutorTransaccional,
            @Value("${transfers.tope-diario:10000000}") BigDecimal topeDiario,
            Clock reloj
    ) {
        return new RealizarTransferenciaUseCase(
                cuentaRepositoryPort,
                transferenciaRepositoryPort,
                festivosPort,
                idempotenciaRepositoryPort,
                ejecutorTransaccional,
                topeDiario,
                reloj
        );
    }
}
