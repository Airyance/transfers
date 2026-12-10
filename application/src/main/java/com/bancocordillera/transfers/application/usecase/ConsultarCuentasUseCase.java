package com.bancocordillera.transfers.application.usecase;

import com.bancocordillera.transfers.application.port.CuentaRepositoryPort;
import com.bancocordillera.transfers.application.port.FestivosPort;
import com.bancocordillera.transfers.application.port.TransferenciaRepositoryPort;
import com.bancocordillera.transfers.domain.model.Cuenta;
import com.bancocordillera.transfers.domain.service.CalculadoraFechaContable;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Set;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Lista las cuentas de un cliente con la fecha contable vigente y el tope disponible de cada una.
 * El acumulado del día se obtiene con una suma en la base de datos (nunca se trae el historial).
 */
public class ConsultarCuentasUseCase {

    private final CuentaRepositoryPort cuentaRepositoryPort;
    private final TransferenciaRepositoryPort transferenciaRepositoryPort;
    private final FestivosPort festivosPort;
    private final BigDecimal topeDiario;
    private final Clock clock;

    public ConsultarCuentasUseCase(
            CuentaRepositoryPort cuentaRepositoryPort,
            TransferenciaRepositoryPort transferenciaRepositoryPort,
            FestivosPort festivosPort,
            BigDecimal topeDiario,
            Clock clock
    ) {
        this.cuentaRepositoryPort = Objects.requireNonNull(cuentaRepositoryPort);
        this.transferenciaRepositoryPort = Objects.requireNonNull(transferenciaRepositoryPort);
        this.festivosPort = Objects.requireNonNull(festivosPort);
        this.topeDiario = Objects.requireNonNull(topeDiario);
        this.clock = Objects.requireNonNull(clock);
    }

    public record CuentaConTope(Cuenta cuenta, LocalDate fechaContable, BigDecimal topeDisponible) {}

    public Flux<CuentaConTope> ejecutar(String clienteId) {
        if (clienteId == null || clienteId.isBlank()) {
            return Flux.error(new IllegalArgumentException("El clienteId es obligatorio"));
        }
        String cliente = clienteId.trim();

        return Mono.defer(() -> festivosPort.obtenerFestivos()
                        .defaultIfEmpty(Set.of())
                        .map(festivos -> CalculadoraFechaContable.calcular(clock.instant(), festivos)))
                .flatMapMany(fechaContable -> cuentaRepositoryPort.buscarPorClienteId(cliente)
                        // flatMapSequential: consultas en paralelo, pero conserva el orden por id del repositorio
                        .flatMapSequential(cuenta -> transferenciaRepositoryPort
                                .consultarMontoAcumuladoDia(cuenta.id(), fechaContable)
                                .defaultIfEmpty(BigDecimal.ZERO)
                                .map(acumulado -> new CuentaConTope(
                                        cuenta,
                                        fechaContable,
                                        topeDiario.subtract(acumulado).max(BigDecimal.ZERO)))));
    }
}
