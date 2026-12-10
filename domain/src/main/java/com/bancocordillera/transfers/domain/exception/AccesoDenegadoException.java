package com.bancocordillera.transfers.domain.exception;

public class AccesoDenegadoException extends ExcepcionDominio {
  public AccesoDenegadoException(String mensaje) {
    super("ACCESO_DENEGADO", mensaje);
  }
}
