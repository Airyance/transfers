package com.bancocordillera.transfers.dtos.response;

public record ErrorResponse(
        String codigo,
        String mensaje
) {}
