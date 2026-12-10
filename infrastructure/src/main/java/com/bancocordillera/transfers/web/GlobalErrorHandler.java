package com.bancocordillera.transfers.web;

import com.bancocordillera.transfers.domain.exception.AccesoDenegadoException;
import com.bancocordillera.transfers.domain.exception.ConflictoIdempotenciaException;
import com.bancocordillera.transfers.domain.exception.CuentaNoEncontradaException;
import com.bancocordillera.transfers.domain.exception.MismaCuentaException;
import com.bancocordillera.transfers.domain.exception.OperacionCuentaNoPermitidaException;
import com.bancocordillera.transfers.domain.exception.OperacionCuentaNoPermitidaException.RolCuenta;
import com.bancocordillera.transfers.domain.exception.SaldoInsuficienteException;
import com.bancocordillera.transfers.domain.exception.SolicitudInvalidaException;
import com.bancocordillera.transfers.domain.exception.TopeDiarioExcedidoException;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.webflux.error.ErrorWebExceptionHandler;
import org.springframework.core.annotation.Order;
import org.springframework.core.codec.CodecException;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.ServerWebInputException;
import reactor.core.publisher.Mono;

/**
 * Traduce cualquier error a {"codigo","mensaje"} sin detalles internos (contrato 4.2).
 * Los 5xx se registran con su traza; los rechazos de negocio solo con método, ruta y código
 * (nunca números de cuenta ni cuerpos de la solicitud).
 */
@Component
@Order(-2)
public class GlobalErrorHandler implements ErrorWebExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalErrorHandler.class);

    private record ErrorHttp(HttpStatusCode status, String codigo, String mensaje) {}

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {
        if (exchange.getResponse().isCommitted()) {
            return Mono.error(ex);
        }

        ErrorHttp error = resolver(ex);
        registrar(exchange, error, ex);

        exchange.getResponse().setStatusCode(error.status());
        exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);

        String json = "{\"codigo\":\"" + escaparJson(error.codigo()) + "\",\"mensaje\":\"" + escaparJson(error.mensaje()) + "\"}";
        DataBuffer buffer = exchange.getResponse().bufferFactory().wrap(json.getBytes(StandardCharsets.UTF_8));
        return exchange.getResponse().writeWith(Mono.just(buffer));
    }

    private ErrorHttp resolver(Throwable ex) {
        return switch (ex) {
            case SolicitudInvalidaException e -> new ErrorHttp(HttpStatus.BAD_REQUEST, "DATOS_INVALIDOS", e.getMessage());
            case IllegalArgumentException e -> new ErrorHttp(HttpStatus.BAD_REQUEST, "DATOS_INVALIDOS", e.getMessage());
            case ServerWebInputException e -> new ErrorHttp(HttpStatus.BAD_REQUEST, "DATOS_INVALIDOS",
                    "El cuerpo de la solicitud no es válido.");
            case CodecException e -> new ErrorHttp(HttpStatus.BAD_REQUEST, "DATOS_INVALIDOS",
                    "El cuerpo de la solicitud no es válido.");
            case AccesoDenegadoException e -> new ErrorHttp(HttpStatus.FORBIDDEN, "ACCESO_DENEGADO", e.getMessage());
            // Supuesto: una cuenta inexistente responde igual que una ajena para no revelar qué cuentas existen.
            case CuentaNoEncontradaException e -> new ErrorHttp(HttpStatus.FORBIDDEN, "ACCESO_DENEGADO",
                    "La cuenta no existe o no pertenece al cliente autenticado.");
            case ConflictoIdempotenciaException e -> new ErrorHttp(HttpStatus.CONFLICT, "IDEMPOTENCIA_CONFLICTO",
                    "La clave de idempotencia ya fue usada con un cuerpo diferente.");
            case MismaCuentaException e -> new ErrorHttp(HttpStatus.UNPROCESSABLE_CONTENT, "MISMA_CUENTA",
                    "La cuenta de origen y destino no pueden ser la misma.");
            case OperacionCuentaNoPermitidaException e -> new ErrorHttp(HttpStatus.UNPROCESSABLE_CONTENT, "CUENTA_NO_HABILITADA",
                    e.rol() == RolCuenta.DESTINO
                            ? "La cuenta destino no está habilitada para recibir transferencias."
                            : "La cuenta origen no está habilitada para realizar transferencias.");
            case SaldoInsuficienteException e -> new ErrorHttp(HttpStatus.UNPROCESSABLE_CONTENT, "SALDO_INSUFICIENTE",
                    "El saldo disponible de la cuenta origen es insuficiente.");
            case TopeDiarioExcedidoException e -> new ErrorHttp(HttpStatus.UNPROCESSABLE_CONTENT, "TOPE_DIARIO_EXCEDIDO",
                    "La transferencia supera el tope diario permitido para la fecha contable.");
            case ResponseStatusException e when e.getStatusCode().value() == HttpStatus.NOT_FOUND.value() ->
                    new ErrorHttp(HttpStatus.NOT_FOUND, "RECURSO_NO_ENCONTRADO", "El recurso solicitado no existe.");
            case ResponseStatusException e when e.getStatusCode().is4xxClientError() ->
                    new ErrorHttp(e.getStatusCode(), "SOLICITUD_NO_SOPORTADA", "La solicitud no es soportada por el servicio.");
            default -> new ErrorHttp(HttpStatus.INTERNAL_SERVER_ERROR, "ERROR_INTERNO", "No fue posible procesar la solicitud.");
        };
    }

    private void registrar(ServerWebExchange exchange, ErrorHttp error, Throwable ex) {
        String metodo = exchange.getRequest().getMethod().name();
        String ruta = exchange.getRequest().getPath().value();
        if (error.status().is5xxServerError()) {
            log.error("Error no controlado metodo={} ruta={} status={}", metodo, ruta, error.status().value(), ex);
        } else {
            log.info("Solicitud rechazada metodo={} ruta={} status={} codigo={}",
                    metodo, ruta, error.status().value(), error.codigo());
        }
    }

    private String escaparJson(String texto) {
        if (texto == null) {
            return "";
        }
        return texto
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", " ")
                .replace("\r", " ");
    }
}
