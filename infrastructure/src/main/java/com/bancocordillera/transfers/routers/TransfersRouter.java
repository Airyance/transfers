package com.bancocordillera.transfers.routers;


import com.bancocordillera.transfers.web.TransfersHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.server.RequestPredicates;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerResponse;

@Configuration
public class TransfersRouter {

    @Bean
    public RouterFunction<ServerResponse> transferRoutes(TransfersHandler handler) {
        return RouterFunctions.nest(
                RequestPredicates.path("/api/v1").and(RequestPredicates.accept(MediaType.APPLICATION_JSON)),
                RouterFunctions.route()
                        .GET("/clientes/{clienteId}/cuentas", handler::obtenerCuentas)
                        .POST("/transferencias", handler::crearTransferencia)
                        .build()
        );
    }
}
