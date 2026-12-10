package com.bancocordillera.transfers.web;

import com.bancocordillera.transfers.application.usecase.ConsultarCuentasUseCase;
import com.bancocordillera.transfers.application.usecase.ConsultarCuentasUseCase.CuentaConTope;
import com.bancocordillera.transfers.application.usecase.RealizarTransferenciaUseCase;
import com.bancocordillera.transfers.application.usecase.RealizarTransferenciaUseCase.ComandoTransferencia;
import com.bancocordillera.transfers.domain.exception.AccesoDenegadoException;
import com.bancocordillera.transfers.domain.exception.SolicitudInvalidaException;
import com.bancocordillera.transfers.domain.model.ComprobanteTransferencia;
import com.bancocordillera.transfers.dtos.request.TransferenciaRequest;
import com.bancocordillera.transfers.dtos.response.CuentaResponse;
import com.bancocordillera.transfers.dtos.response.TransferenciaResponse;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.server.ServerRequest;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.publisher.Mono;

/**
 * Adaptador HTTP: valida encabezados y formato, traduce la solicitud a un comando del caso de uso y
 * el resultado al contrato 4.2. No contiene reglas de negocio ni accede a repositorios.
 */
@Component
public class TransfersHandler {

    private static final String HEADER_CLIENTE = "X-Cliente-Id";
    private static final String HEADER_IDEMPOTENCY = "Idempotency-Key";
    private static final String ESTADO_APLICADA = "APLICADA";
    private static final Pattern UUID_CANONICO = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    private final ConsultarCuentasUseCase consultarCuentasUseCase;
    private final RealizarTransferenciaUseCase realizarTransferenciaUseCase;

    public TransfersHandler(
            ConsultarCuentasUseCase consultarCuentasUseCase,
            RealizarTransferenciaUseCase realizarTransferenciaUseCase
    ) {
        this.consultarCuentasUseCase = Objects.requireNonNull(consultarCuentasUseCase);
        this.realizarTransferenciaUseCase = Objects.requireNonNull(realizarTransferenciaUseCase);
    }

    public Mono<ServerResponse> obtenerCuentas(ServerRequest request) {
        String clientePath = request.pathVariable("clienteId");
        String clienteHeader = request.headers().firstHeader(HEADER_CLIENTE);

        if (clienteHeader == null || clienteHeader.isBlank() || !clientePath.equals(clienteHeader.trim())) {
            return Mono.error(new AccesoDenegadoException("El cliente autenticado no coincide con el recurso solicitado."));
        }

        return consultarCuentasUseCase.ejecutar(clientePath)
                .map(TransfersHandler::aCuentaResponse)
                .collectList()
                .flatMap(cuentas -> ServerResponse.ok()
                        .contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(cuentas));
    }

    public Mono<ServerResponse> crearTransferencia(ServerRequest request) {
        String clienteHeader = request.headers().firstHeader(HEADER_CLIENTE);
        String idempotencyKey = request.headers().firstHeader(HEADER_IDEMPOTENCY);

        if (clienteHeader == null || clienteHeader.isBlank()) {
            return Mono.error(new AccesoDenegadoException("Falta el encabezado X-Cliente-Id."));
        }
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return Mono.error(new SolicitudInvalidaException("El encabezado Idempotency-Key es obligatorio."));
        }
        if (!UUID_CANONICO.matcher(idempotencyKey.trim()).matches()) {
            return Mono.error(new SolicitudInvalidaException("El encabezado Idempotency-Key debe ser un UUID."));
        }

        String clienteId = clienteHeader.trim();
        String clave = idempotencyKey.trim();

        return request.bodyToMono(TransferenciaRequest.class)
                .switchIfEmpty(Mono.error(() -> new SolicitudInvalidaException("El cuerpo de la solicitud es obligatorio.")))
                .flatMap(body -> {
                    body.validar();
                    return realizarTransferenciaUseCase.ejecutar(new ComandoTransferencia(
                            clave,
                            clienteId,
                            body.cuentaOrigenId(),
                            body.cuentaDestinoId(),
                            body.monto(),
                            body.descripcion().trim()));
                })
                .flatMap(resultado -> ServerResponse.status(HttpStatus.CREATED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(aTransferenciaResponse(resultado.comprobante())));
    }

    private static CuentaResponse aCuentaResponse(CuentaConTope item) {
        return new CuentaResponse(
                item.cuenta().id(),
                item.cuenta().tipo(),
                item.cuenta().alias(),
                item.cuenta().numeroEnmascarado(),
                item.cuenta().estado().name(),
                aPesos(item.cuenta().saldoDisponible()),
                item.fechaContable(),
                aPesos(item.topeDisponible())
        );
    }

    private static TransferenciaResponse aTransferenciaResponse(ComprobanteTransferencia comprobante) {
        return new TransferenciaResponse(
                comprobante.transferenciaId(),
                ESTADO_APLICADA,
                comprobante.fechaContable(),
                aPesos(comprobante.monto()),
                aPesos(comprobante.saldoDisponibleOrigen())
        );
    }

    /** Los montos son enteros en pesos (contrato 4.2); la BD los guarda con 2 decimales en cero. */
    private static long aPesos(BigDecimal valor) {
        return valor.longValueExact();
    }
}
