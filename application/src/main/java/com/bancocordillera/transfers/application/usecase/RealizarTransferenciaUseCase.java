package com.bancocordillera.transfers.application.usecase;

import com.bancocordillera.transfers.application.port.ClaveIdempotenciaDuplicadaException;
import com.bancocordillera.transfers.application.port.CuentaRepositoryPort;
import com.bancocordillera.transfers.application.port.EjecutorTransaccional;
import com.bancocordillera.transfers.application.port.FestivosPort;
import com.bancocordillera.transfers.application.port.IdempotenciaRepositoryPort;
import com.bancocordillera.transfers.application.port.TransferenciaRepositoryPort;
import com.bancocordillera.transfers.domain.exception.AccesoDenegadoException;
import com.bancocordillera.transfers.domain.exception.ConflictoIdempotenciaException;
import com.bancocordillera.transfers.domain.exception.CuentaNoEncontradaException;
import com.bancocordillera.transfers.domain.exception.MismaCuentaException;
import com.bancocordillera.transfers.domain.exception.OperacionCuentaNoPermitidaException;
import com.bancocordillera.transfers.domain.exception.OperacionCuentaNoPermitidaException.RolCuenta;
import com.bancocordillera.transfers.domain.exception.SaldoInsuficienteException;
import com.bancocordillera.transfers.domain.exception.TopeDiarioExcedidoException;
import com.bancocordillera.transfers.domain.model.ComprobanteTransferencia;
import com.bancocordillera.transfers.domain.model.Cuenta;
import com.bancocordillera.transfers.domain.model.IdempotenciaTransferencia;
import com.bancocordillera.transfers.domain.model.Transferencia;
import com.bancocordillera.transfers.domain.service.CalculadoraFechaContable;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Orquesta una transferencia entre cuentas propias, incluida la idempotencia.
 *
 * <p><b>Idempotencia:</b> una misma (Idempotency-Key, cliente) con el mismo contenido devuelve el
 * comprobante original sin volver a aplicar; con otro contenido emite {@link ConflictoIdempotenciaException}.
 * Si dos solicitudes con la misma clave llegan a la vez, la segunda falla al guardar el registro
 * ({@link ClaveIdempotenciaDuplicadaException}), su transacción se revierte completa y se responde con el
 * registro que dejó la primera.
 *
 * <p><b>Concurrencia:</b> dentro de la transacción se bloquean las filas de origen y destino
 * ({@code SELECT ... FOR UPDATE}) siempre ordenadas por id, de modo que el saldo y el acumulado del día
 * se leen de forma consistente y dos transferencias cruzadas no se interbloquean. El débito además es
 * condicional en la base de datos.
 */
public class RealizarTransferenciaUseCase {

    private final CuentaRepositoryPort cuentaRepositoryPort;
    private final TransferenciaRepositoryPort transferenciaRepositoryPort;
    private final FestivosPort festivosPort;
    private final IdempotenciaRepositoryPort idempotenciaRepositoryPort;
    private final EjecutorTransaccional ejecutorTransaccional;
    private final BigDecimal topeDiario;
    private final Clock clock;

    public RealizarTransferenciaUseCase(
            CuentaRepositoryPort cuentaRepositoryPort,
            TransferenciaRepositoryPort transferenciaRepositoryPort,
            FestivosPort festivosPort,
            IdempotenciaRepositoryPort idempotenciaRepositoryPort,
            EjecutorTransaccional ejecutorTransaccional,
            BigDecimal topeDiario,
            Clock clock
    ) {
        this.cuentaRepositoryPort = Objects.requireNonNull(cuentaRepositoryPort);
        this.transferenciaRepositoryPort = Objects.requireNonNull(transferenciaRepositoryPort);
        this.festivosPort = Objects.requireNonNull(festivosPort);
        this.idempotenciaRepositoryPort = Objects.requireNonNull(idempotenciaRepositoryPort);
        this.ejecutorTransaccional = Objects.requireNonNull(ejecutorTransaccional);
        this.topeDiario = Objects.requireNonNull(topeDiario);
        this.clock = Objects.requireNonNull(clock);
    }

    public record ComandoTransferencia(
            String idempotencyKey,
            String clienteId,
            String cuentaOrigenId,
            String cuentaDestinoId,
            BigDecimal monto,
            String descripcion
    ) {}

    /** @param repetida {@code true} si el comprobante proviene de una ejecución anterior con la misma clave. */
    public record ResultadoTransferencia(ComprobanteTransferencia comprobante, boolean repetida) {}

    public Mono<ResultadoTransferencia> ejecutar(ComandoTransferencia cmd) {
        Objects.requireNonNull(cmd, "El comando de transferencia es obligatorio");
        if (cmd.monto() == null || cmd.monto().compareTo(BigDecimal.ZERO) <= 0) {
            return Mono.error(new IllegalArgumentException("El monto debe ser mayor que cero"));
        }
        if (cmd.cuentaOrigenId().equals(cmd.cuentaDestinoId())) {
            return Mono.error(new MismaCuentaException());
        }

        String huella = huella(cmd);

        return buscarEjecucionPrevia(cmd, huella)
                .switchIfEmpty(Mono.defer(() -> ejecutorTransaccional.enTransaccion(ejecutarNueva(cmd, huella))
                        .onErrorResume(ClaveIdempotenciaDuplicadaException.class, duplicada ->
                                buscarEjecucionPrevia(cmd, huella).switchIfEmpty(Mono.error(duplicada)))));
    }

    private Mono<ResultadoTransferencia> buscarEjecucionPrevia(ComandoTransferencia cmd, String huella) {
        return idempotenciaRepositoryPort.buscarPorClaveYCliente(cmd.idempotencyKey(), cmd.clienteId())
                .flatMap(previa -> previa.coincideConHash(huella)
                        ? Mono.just(new ResultadoTransferencia(previa.comprobante(), true))
                        : Mono.error(new ConflictoIdempotenciaException(cmd.idempotencyKey())));
    }

    private Mono<ResultadoTransferencia> ejecutarNueva(ComandoTransferencia cmd, String huella) {
        return Mono.defer(() -> {
            Instant ahoraUtc = clock.instant();
            return bloquearCuentasEnOrden(cmd)
                    .flatMap(cuentas -> festivosPort.obtenerFestivos()
                            .defaultIfEmpty(Set.of())
                            .flatMap(festivos -> validarYAplicar(
                                    cmd,
                                    cuentas.get(cmd.cuentaOrigenId()),
                                    cuentas.get(cmd.cuentaDestinoId()),
                                    CalculadoraFechaContable.calcular(ahoraUtc, festivos),
                                    ahoraUtc)))
                    .flatMap(comprobante -> idempotenciaRepositoryPort
                            .guardar(new IdempotenciaTransferencia(
                                    cmd.idempotencyKey(), cmd.clienteId(), huella, comprobante, ahoraUtc))
                            .thenReturn(new ResultadoTransferencia(comprobante, false)));
        });
    }

    /** Bloquea origen y destino ordenados por id para que dos transferencias cruzadas no se interbloqueen. */
    private Mono<Map<String, Cuenta>> bloquearCuentasEnOrden(ComandoTransferencia cmd) {
        return Flux.just(cmd.cuentaOrigenId(), cmd.cuentaDestinoId())
                .sort()
                .concatMap(id -> cuentaRepositoryPort.bloquearPorId(id)
                        .switchIfEmpty(Mono.error(() -> new CuentaNoEncontradaException(id))))
                .collectMap(Cuenta::id);
    }

    private Mono<ComprobanteTransferencia> validarYAplicar(
            ComandoTransferencia cmd, Cuenta origen, Cuenta destino, LocalDate fechaContable, Instant ahoraUtc) {

        if (!origen.clienteId().equals(cmd.clienteId())) {
            return Mono.error(new AccesoDenegadoException("La cuenta origen no pertenece al cliente autenticado."));
        }
        if (!destino.clienteId().equals(cmd.clienteId())) {
            return Mono.error(new AccesoDenegadoException("La cuenta destino no pertenece al cliente autenticado."));
        }
        if (origen.estado() != Cuenta.EstadoCuenta.ACTIVA) {
            return Mono.error(new OperacionCuentaNoPermitidaException(RolCuenta.ORIGEN, origen.id()));
        }
        if (destino.estado() != Cuenta.EstadoCuenta.ACTIVA) {
            return Mono.error(new OperacionCuentaNoPermitidaException(RolCuenta.DESTINO, destino.id()));
        }
        if (origen.saldoDisponible().compareTo(cmd.monto()) < 0) {
            return Mono.error(new SaldoInsuficienteException(origen.id()));
        }

        return transferenciaRepositoryPort.consultarMontoAcumuladoDia(origen.id(), fechaContable)
                .defaultIfEmpty(BigDecimal.ZERO)
                .flatMap(acumulado -> {
                    if (acumulado.add(cmd.monto()).compareTo(topeDiario) > 0) {
                        return Mono.error(new TopeDiarioExcedidoException(
                                "Se excede el tope diario para la fecha contable " + fechaContable));
                    }
                    return aplicarMovimientos(cmd, origen, destino, fechaContable, ahoraUtc);
                });
    }

    private Mono<ComprobanteTransferencia> aplicarMovimientos(
            ComandoTransferencia cmd, Cuenta origen, Cuenta destino, LocalDate fechaContable, Instant ahoraUtc) {

        Cuenta origenDebitada = origen.debitar(cmd.monto());

        Transferencia transferencia = Transferencia.crearCompletada(
                "TRF-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
                origen.id(),
                destino.id(),
                cmd.monto(),
                cmd.descripcion(),
                ahoraUtc,
                fechaContable
        );

        Mono<Void> debito = Mono.defer(() -> cuentaRepositoryPort.debitar(origen.id(), cmd.monto()))
                .filter(Boolean::booleanValue)
                .switchIfEmpty(Mono.error(() -> new SaldoInsuficienteException(origen.id())))
                .then();

        Mono<Void> credito = Mono.defer(() -> cuentaRepositoryPort.acreditar(destino.id(), cmd.monto()))
                .filter(Boolean::booleanValue)
                .switchIfEmpty(Mono.error(() -> new OperacionCuentaNoPermitidaException(RolCuenta.DESTINO, destino.id())))
                .then();

        return debito
                .then(credito)
                .then(Mono.defer(() -> transferenciaRepositoryPort.guardar(transferencia)))
                .map(guardada -> new ComprobanteTransferencia(
                        guardada.id(),
                        guardada.fechaContable(),
                        guardada.monto(),
                        origenDebitada.saldoDisponible()));
    }

    /**
     * Huella SHA-256 del contenido de la intención. La descripción se compara sin espacios exteriores y el
     * monto por valor (1000 y 1000.00 son la misma intención).
     */
    static String huella(ComandoTransferencia cmd) {
        String canonico = String.join("|",
                cmd.cuentaOrigenId(),
                cmd.cuentaDestinoId(),
                cmd.monto().stripTrailingZeros().toPlainString(),
                cmd.descripcion() == null ? "" : cmd.descripcion().trim());
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonico.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no disponible en la JVM", e);
        }
    }
}
