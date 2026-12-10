package com.bancocordillera.transfers.application.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bancocordillera.transfers.application.port.ClaveIdempotenciaDuplicadaException;
import com.bancocordillera.transfers.application.port.CuentaRepositoryPort;
import com.bancocordillera.transfers.application.port.EjecutorTransaccional;
import com.bancocordillera.transfers.application.port.FestivosPort;
import com.bancocordillera.transfers.application.port.IdempotenciaRepositoryPort;
import com.bancocordillera.transfers.application.port.TransferenciaRepositoryPort;
import com.bancocordillera.transfers.application.usecase.RealizarTransferenciaUseCase.ComandoTransferencia;
import com.bancocordillera.transfers.application.usecase.RealizarTransferenciaUseCase.ResultadoTransferencia;
import com.bancocordillera.transfers.domain.exception.AccesoDenegadoException;
import com.bancocordillera.transfers.domain.exception.ConflictoIdempotenciaException;
import com.bancocordillera.transfers.domain.exception.CuentaNoEncontradaException;
import com.bancocordillera.transfers.domain.exception.MismaCuentaException;
import com.bancocordillera.transfers.domain.exception.OperacionCuentaNoPermitidaException;
import com.bancocordillera.transfers.domain.exception.SaldoInsuficienteException;
import com.bancocordillera.transfers.domain.exception.TopeDiarioExcedidoException;
import com.bancocordillera.transfers.domain.model.ComprobanteTransferencia;
import com.bancocordillera.transfers.domain.model.Cuenta;
import com.bancocordillera.transfers.domain.model.Cuenta.EstadoCuenta;
import com.bancocordillera.transfers.domain.model.IdempotenciaTransferencia;
import com.bancocordillera.transfers.domain.model.Transferencia;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
@DisplayName("RealizarTransferenciaUseCase")
class RealizarTransferenciaUseCaseTest {

    private static final BigDecimal TOPE_DIARIO = new BigDecimal("10000000");
    /** Jueves 2026-12-10 10:00 en Bogotá: la fecha contable es el mismo día. */
    private static final Instant AHORA = Instant.parse("2026-12-10T15:00:00Z");
    private static final Clock RELOJ = Clock.fixed(AHORA, ZoneOffset.UTC);
    private static final LocalDate FECHA_CONTABLE = LocalDate.parse("2026-12-10");
    private static final String CLIENTE = "CLI-0007";
    /** Ids elegidos para que el orden de bloqueo (alfabético) sea destino → origen. */
    private static final String ORIGEN = "CTA-B-ORIGEN";
    private static final String DESTINO = "CTA-A-DESTINO";
    private static final String CLAVE = "6f1c2d4e-1111-4111-8111-111111111111";

    @Mock
    private CuentaRepositoryPort cuentaRepositoryPort;
    @Mock
    private TransferenciaRepositoryPort transferenciaRepositoryPort;
    @Mock
    private FestivosPort festivosPort;
    @Mock
    private IdempotenciaRepositoryPort idempotenciaRepositoryPort;

    /** Ejecutor de prueba: no abre transacción real, pero cuenta cuántas veces se usa la frontera transaccional. */
    private final AtomicInteger transaccionesAbiertas = new AtomicInteger();
    private final EjecutorTransaccional ejecutorTransaccional = new EjecutorTransaccional() {
        @Override
        public <T> Mono<T> enTransaccion(Mono<T> operacion) {
            transaccionesAbiertas.incrementAndGet();
            return operacion;
        }
    };

    private RealizarTransferenciaUseCase useCase;

    @BeforeEach
    void setUp() {
        useCase = new RealizarTransferenciaUseCase(cuentaRepositoryPort, transferenciaRepositoryPort,
                festivosPort, idempotenciaRepositoryPort, ejecutorTransaccional, TOPE_DIARIO, RELOJ);
    }

    // ---------- Object Mother ----------

    private static Cuenta cuenta(String id, String clienteId, String saldo, EstadoCuenta estado) {
        return new Cuenta(id, clienteId, "AHORROS", "Alias", "045712094821", new BigDecimal(saldo), estado);
    }

    private static ComandoTransferencia comando(String origen, String destino, String monto) {
        return new ComandoTransferencia(CLAVE, CLIENTE, origen, destino, new BigDecimal(monto), "Pago arriendo");
    }

    private static IdempotenciaTransferencia registroPrevio(String hash) {
        ComprobanteTransferencia comprobante = new ComprobanteTransferencia(
                "TRF-PREVIA", FECHA_CONTABLE, new BigDecimal("1000"), new BigDecimal("49000"));
        return new IdempotenciaTransferencia(CLAVE, CLIENTE, hash, comprobante, AHORA);
    }

    private void sinRegistroIdempotencia() {
        when(idempotenciaRepositoryPort.buscarPorClaveYCliente(CLAVE, CLIENTE)).thenReturn(Mono.empty());
    }

    private void cuentasBloqueadas(Cuenta origen, Cuenta destino) {
        when(cuentaRepositoryPort.bloquearPorId(ORIGEN)).thenReturn(Mono.just(origen));
        when(cuentaRepositoryPort.bloquearPorId(DESTINO)).thenReturn(Mono.just(destino));
        when(festivosPort.obtenerFestivos()).thenReturn(Mono.just(Set.of()));
    }

    private void escriturasExitosas() {
        when(cuentaRepositoryPort.debitar(anyString(), any())).thenReturn(Mono.just(true));
        when(cuentaRepositoryPort.acreditar(anyString(), any())).thenReturn(Mono.just(true));
        when(transferenciaRepositoryPort.guardar(any())).thenAnswer(inv -> Mono.just(inv.getArgument(0)));
    }

    private void verificarSinEscrituras() {
        verify(cuentaRepositoryPort, never()).debitar(anyString(), any());
        verify(cuentaRepositoryPort, never()).acreditar(anyString(), any());
        verify(transferenciaRepositoryPort, never()).guardar(any());
        verify(idempotenciaRepositoryPort, never()).guardar(any());
    }

    @Nested
    @DisplayName("Validaciones previas")
    class ValidacionesPrevias {

        @Test
        void constructor_conRelojNulo_debeLanzarNullPointerException() {
            // Arrange
            Clock relojNulo = null;

            // Act & Assert
            assertThatThrownBy(() -> new RealizarTransferenciaUseCase(cuentaRepositoryPort, transferenciaRepositoryPort,
                    festivosPort, idempotenciaRepositoryPort, ejecutorTransaccional, TOPE_DIARIO, relojNulo))
                    .isInstanceOf(NullPointerException.class);
        }

        @Test
        void ejecutar_conComandoNulo_debeLanzarNullPointerException() {
            // Arrange
            ComandoTransferencia comandoNulo = null;

            // Act & Assert
            assertThatThrownBy(() -> useCase.ejecutar(comandoNulo))
                    .isInstanceOf(NullPointerException.class);
        }

        @Test
        void ejecutar_conMismaCuenta_debeEmitirMismaCuentaSinTocarRepositorios() {
            // Arrange
            ComandoTransferencia cmd = comando(ORIGEN, ORIGEN, "1000");

            // Act
            Mono<ResultadoTransferencia> resultado = useCase.ejecutar(cmd);

            // Assert
            StepVerifier.create(resultado).expectError(MismaCuentaException.class).verify();
            verifyNoInteractions(idempotenciaRepositoryPort, cuentaRepositoryPort);
        }

        @Test
        void ejecutar_conMontoCero_debeEmitirIllegalArgumentException() {
            // Arrange
            ComandoTransferencia cmd = comando(ORIGEN, DESTINO, "0");

            // Act
            Mono<ResultadoTransferencia> resultado = useCase.ejecutar(cmd);

            // Assert
            StepVerifier.create(resultado)
                    .expectErrorMatches(e -> e instanceof IllegalArgumentException
                            && e.getMessage().contains("mayor que cero"))
                    .verify();
            verifyNoInteractions(idempotenciaRepositoryPort);
        }
    }

    @Nested
    @DisplayName("Idempotencia")
    class Idempotencia {

        @Test
        void ejecutar_conRegistroPrevioYMismoContenido_debeDevolverComprobanteOriginalSinTransaccion() {
            // Arrange
            ComandoTransferencia cmd = comando(ORIGEN, DESTINO, "1000");
            IdempotenciaTransferencia previo = registroPrevio(RealizarTransferenciaUseCase.huella(cmd));
            when(idempotenciaRepositoryPort.buscarPorClaveYCliente(CLAVE, CLIENTE)).thenReturn(Mono.just(previo));

            // Act
            Mono<ResultadoTransferencia> resultado = useCase.ejecutar(cmd);

            // Assert
            StepVerifier.create(resultado)
                    .assertNext(r -> {
                        assertThat(r.repetida()).isTrue();
                        assertThat(r.comprobante()).isEqualTo(previo.comprobante());
                    })
                    .verifyComplete();
            assertThat(transaccionesAbiertas).hasValue(0);
            verifyNoInteractions(cuentaRepositoryPort, transferenciaRepositoryPort);
        }

        @Test
        void ejecutar_conRegistroPrevioYContenidoDistinto_debeEmitirConflicto() {
            // Arrange
            when(idempotenciaRepositoryPort.buscarPorClaveYCliente(CLAVE, CLIENTE))
                    .thenReturn(Mono.just(registroPrevio("otra-huella")));

            // Act
            Mono<ResultadoTransferencia> resultado = useCase.ejecutar(comando(ORIGEN, DESTINO, "1000"));

            // Assert
            StepVerifier.create(resultado).expectError(ConflictoIdempotenciaException.class).verify();
            verifyNoInteractions(cuentaRepositoryPort);
        }

        @Test
        void ejecutar_cuandoOtraSolicitudGuardaLaMismaClaveALaVez_debeDevolverElComprobanteDeLaPrimera() {
            // Arrange: no hay registro al empezar; al guardar choca con el de otra solicitud simultánea
            ComandoTransferencia cmd = comando(ORIGEN, DESTINO, "1000");
            IdempotenciaTransferencia ganadora = registroPrevio(RealizarTransferenciaUseCase.huella(cmd));
            when(idempotenciaRepositoryPort.buscarPorClaveYCliente(CLAVE, CLIENTE))
                    .thenReturn(Mono.empty())
                    .thenReturn(Mono.just(ganadora));
            cuentasBloqueadas(
                    cuenta(ORIGEN, CLIENTE, "50000", EstadoCuenta.ACTIVA),
                    cuenta(DESTINO, CLIENTE, "0", EstadoCuenta.ACTIVA));
            when(transferenciaRepositoryPort.consultarMontoAcumuladoDia(ORIGEN, FECHA_CONTABLE))
                    .thenReturn(Mono.just(BigDecimal.ZERO));
            escriturasExitosas();
            when(idempotenciaRepositoryPort.guardar(any()))
                    .thenReturn(Mono.error(new ClaveIdempotenciaDuplicadaException(CLAVE, null)));

            // Act
            Mono<ResultadoTransferencia> resultado = useCase.ejecutar(cmd);

            // Assert
            StepVerifier.create(resultado)
                    .assertNext(r -> {
                        assertThat(r.repetida()).isTrue();
                        assertThat(r.comprobante().transferenciaId()).isEqualTo("TRF-PREVIA");
                    })
                    .verifyComplete();
        }

        @Test
        void ejecutar_cuandoLaClaveEstaDuplicadaPeroNoSeEncuentra_debePropagarElError() {
            // Arrange
            sinRegistroIdempotencia();
            cuentasBloqueadas(
                    cuenta(ORIGEN, CLIENTE, "50000", EstadoCuenta.ACTIVA),
                    cuenta(DESTINO, CLIENTE, "0", EstadoCuenta.ACTIVA));
            when(transferenciaRepositoryPort.consultarMontoAcumuladoDia(ORIGEN, FECHA_CONTABLE))
                    .thenReturn(Mono.just(BigDecimal.ZERO));
            escriturasExitosas();
            when(idempotenciaRepositoryPort.guardar(any()))
                    .thenReturn(Mono.error(new ClaveIdempotenciaDuplicadaException(CLAVE, null)));

            // Act
            Mono<ResultadoTransferencia> resultado = useCase.ejecutar(comando(ORIGEN, DESTINO, "1000"));

            // Assert
            StepVerifier.create(resultado).expectError(ClaveIdempotenciaDuplicadaException.class).verify();
        }

        @Test
        void huella_conMismaIntencionEscritaDistinto_debeSerIgual() {
            // Arrange
            ComandoTransferencia a = new ComandoTransferencia(CLAVE, CLIENTE, ORIGEN, DESTINO, new BigDecimal("1000"), "Pago");
            ComandoTransferencia b = new ComandoTransferencia(CLAVE, CLIENTE, ORIGEN, DESTINO, new BigDecimal("1000.00"), "  Pago ");

            // Act
            String huellaA = RealizarTransferenciaUseCase.huella(a);
            String huellaB = RealizarTransferenciaUseCase.huella(b);

            // Assert
            assertThat(huellaA).isEqualTo(huellaB).hasSize(64);
        }

        @Test
        void huella_conMontoDistinto_debeSerDistinta() {
            // Arrange
            ComandoTransferencia a = comando(ORIGEN, DESTINO, "1000");
            ComandoTransferencia b = comando(ORIGEN, DESTINO, "1001");

            // Act & Assert
            assertThat(RealizarTransferenciaUseCase.huella(a)).isNotEqualTo(RealizarTransferenciaUseCase.huella(b));
        }
    }

    @Nested
    @DisplayName("Titularidad (403)")
    class Titularidad {

        @Test
        void ejecutar_conCuentaInexistente_debeEmitirCuentaNoEncontrada() {
            // Arrange
            sinRegistroIdempotencia();
            when(cuentaRepositoryPort.bloquearPorId(DESTINO))
                    .thenReturn(Mono.just(cuenta(DESTINO, CLIENTE, "0", EstadoCuenta.ACTIVA)));
            when(cuentaRepositoryPort.bloquearPorId(ORIGEN)).thenReturn(Mono.empty());

            // Act
            Mono<ResultadoTransferencia> resultado = useCase.ejecutar(comando(ORIGEN, DESTINO, "1000"));

            // Assert
            StepVerifier.create(resultado)
                    .expectErrorMatches(e -> e instanceof CuentaNoEncontradaException && e.getMessage().contains(ORIGEN))
                    .verify();
            verificarSinEscrituras();
        }

        @Test
        void ejecutar_conCuentaOrigenDeOtroCliente_debeEmitirAccesoDenegado() {
            // Arrange
            sinRegistroIdempotencia();
            cuentasBloqueadas(
                    cuenta(ORIGEN, "CLI-OTRO", "50000", EstadoCuenta.ACTIVA),
                    cuenta(DESTINO, CLIENTE, "0", EstadoCuenta.ACTIVA));

            // Act
            Mono<ResultadoTransferencia> resultado = useCase.ejecutar(comando(ORIGEN, DESTINO, "1000"));

            // Assert
            StepVerifier.create(resultado)
                    .expectErrorMatches(e -> e instanceof AccesoDenegadoException && e.getMessage().contains("origen"))
                    .verify();
            verificarSinEscrituras();
        }

        @Test
        void ejecutar_conCuentaDestinoDeOtroCliente_debeEmitirAccesoDenegado() {
            // Arrange
            sinRegistroIdempotencia();
            cuentasBloqueadas(
                    cuenta(ORIGEN, CLIENTE, "50000", EstadoCuenta.ACTIVA),
                    cuenta(DESTINO, "CLI-OTRO", "0", EstadoCuenta.ACTIVA));

            // Act
            Mono<ResultadoTransferencia> resultado = useCase.ejecutar(comando(ORIGEN, DESTINO, "1000"));

            // Assert
            StepVerifier.create(resultado)
                    .expectErrorMatches(e -> e instanceof AccesoDenegadoException && e.getMessage().contains("destino"))
                    .verify();
            verificarSinEscrituras();
        }
    }

    @Nested
    @DisplayName("Reglas de negocio (422)")
    class ReglasNegocio {

        @Test
        void ejecutar_conCuentaOrigenBloqueada_debeEmitirOperacionNoPermitida() {
            // Arrange
            sinRegistroIdempotencia();
            cuentasBloqueadas(
                    cuenta(ORIGEN, CLIENTE, "50000", EstadoCuenta.BLOQUEADA),
                    cuenta(DESTINO, CLIENTE, "0", EstadoCuenta.ACTIVA));

            // Act
            Mono<ResultadoTransferencia> resultado = useCase.ejecutar(comando(ORIGEN, DESTINO, "1000"));

            // Assert
            StepVerifier.create(resultado)
                    .expectErrorMatches(e -> e instanceof OperacionCuentaNoPermitidaException
                            && e.getMessage().contains("origen"))
                    .verify();
            verificarSinEscrituras();
        }

        @Test
        void ejecutar_conSaldoInsuficiente_debeEmitirSaldoInsuficiente() {
            // Arrange
            sinRegistroIdempotencia();
            cuentasBloqueadas(
                    cuenta(ORIGEN, CLIENTE, "999", EstadoCuenta.ACTIVA),
                    cuenta(DESTINO, CLIENTE, "0", EstadoCuenta.ACTIVA));

            // Act
            Mono<ResultadoTransferencia> resultado = useCase.ejecutar(comando(ORIGEN, DESTINO, "1000"));

            // Assert
            StepVerifier.create(resultado).expectError(SaldoInsuficienteException.class).verify();
            verificarSinEscrituras();
        }

        @Test
        void ejecutar_cuandoAcumuladoMasMontoSuperaTope_debeEmitirTopeDiarioExcedido() {
            // Arrange
            sinRegistroIdempotencia();
            cuentasBloqueadas(
                    cuenta(ORIGEN, CLIENTE, "5000000", EstadoCuenta.ACTIVA),
                    cuenta(DESTINO, CLIENTE, "0", EstadoCuenta.ACTIVA));
            when(transferenciaRepositoryPort.consultarMontoAcumuladoDia(ORIGEN, FECHA_CONTABLE))
                    .thenReturn(Mono.just(new BigDecimal("9800000")));

            // Act
            Mono<ResultadoTransferencia> resultado = useCase.ejecutar(comando(ORIGEN, DESTINO, "300000"));

            // Assert
            StepVerifier.create(resultado)
                    .expectErrorMatches(e -> e instanceof TopeDiarioExcedidoException
                            && e.getMessage().contains(FECHA_CONTABLE.toString()))
                    .verify();
            verificarSinEscrituras();
        }

        @Test
        void ejecutar_cuandoDebitoCondicionalNoAplica_debeEmitirSaldoInsuficienteSinAcreditar() {
            // Arrange: la validación en memoria pasa, pero la BD rechaza el débito (barrera final)
            sinRegistroIdempotencia();
            cuentasBloqueadas(
                    cuenta(ORIGEN, CLIENTE, "5000", EstadoCuenta.ACTIVA),
                    cuenta(DESTINO, CLIENTE, "0", EstadoCuenta.ACTIVA));
            when(transferenciaRepositoryPort.consultarMontoAcumuladoDia(ORIGEN, FECHA_CONTABLE))
                    .thenReturn(Mono.just(BigDecimal.ZERO));
            when(cuentaRepositoryPort.debitar(ORIGEN, new BigDecimal("1000"))).thenReturn(Mono.just(false));

            // Act
            Mono<ResultadoTransferencia> resultado = useCase.ejecutar(comando(ORIGEN, DESTINO, "1000"));

            // Assert
            StepVerifier.create(resultado).expectError(SaldoInsuficienteException.class).verify();
            verify(cuentaRepositoryPort, never()).acreditar(anyString(), any());
            verify(transferenciaRepositoryPort, never()).guardar(any());
        }

        @Test
        void ejecutar_cuandoCreditoNoAplica_debeRevertirConCuentaNoEncontradaSinGuardar() {
            // Arrange
            sinRegistroIdempotencia();
            cuentasBloqueadas(
                    cuenta(ORIGEN, CLIENTE, "5000", EstadoCuenta.ACTIVA),
                    cuenta(DESTINO, CLIENTE, "0", EstadoCuenta.ACTIVA));
            when(transferenciaRepositoryPort.consultarMontoAcumuladoDia(ORIGEN, FECHA_CONTABLE))
                    .thenReturn(Mono.just(BigDecimal.ZERO));
            when(cuentaRepositoryPort.debitar(ORIGEN, new BigDecimal("1000"))).thenReturn(Mono.just(true));
            when(cuentaRepositoryPort.acreditar(DESTINO, new BigDecimal("1000"))).thenReturn(Mono.just(false));

            // Act
            Mono<ResultadoTransferencia> resultado = useCase.ejecutar(comando(ORIGEN, DESTINO, "1000"));

            // Assert
            StepVerifier.create(resultado).expectError(CuentaNoEncontradaException.class).verify();
            verify(transferenciaRepositoryPort, never()).guardar(any());
        }
    }

    @Nested
    @DisplayName("Camino feliz")
    class CaminoFeliz {

        @Test
        void ejecutar_conDatosValidos_debeAplicarEnTransaccionYGuardarComprobante() {
            // Arrange
            sinRegistroIdempotencia();
            cuentasBloqueadas(
                    cuenta(ORIGEN, CLIENTE, "1000000", EstadoCuenta.ACTIVA),
                    cuenta(DESTINO, CLIENTE, "200000", EstadoCuenta.ACTIVA));
            when(transferenciaRepositoryPort.consultarMontoAcumuladoDia(ORIGEN, FECHA_CONTABLE))
                    .thenReturn(Mono.empty());
            escriturasExitosas();
            when(idempotenciaRepositoryPort.guardar(any())).thenAnswer(inv -> Mono.just(inv.getArgument(0)));
            ComandoTransferencia cmd = comando(ORIGEN, DESTINO, "250000");

            // Act
            Mono<ResultadoTransferencia> resultado = useCase.ejecutar(cmd);

            // Assert
            StepVerifier.create(resultado)
                    .assertNext(r -> {
                        assertThat(r.repetida()).isFalse();
                        assertThat(r.comprobante().transferenciaId()).matches("^TRF-[0-9A-F]{8}$");
                        assertThat(r.comprobante().fechaContable()).isEqualTo(FECHA_CONTABLE);
                        assertThat(r.comprobante().monto()).isEqualByComparingTo("250000");
                        assertThat(r.comprobante().saldoDisponibleOrigen()).isEqualByComparingTo("750000");
                    })
                    .verifyComplete();
            assertThat(transaccionesAbiertas).hasValue(1);

            InOrder orden = inOrder(cuentaRepositoryPort, transferenciaRepositoryPort, idempotenciaRepositoryPort);
            orden.verify(cuentaRepositoryPort).bloquearPorId(DESTINO); // orden alfabético: evita interbloqueos
            orden.verify(cuentaRepositoryPort).bloquearPorId(ORIGEN);
            orden.verify(cuentaRepositoryPort).debitar(ORIGEN, new BigDecimal("250000"));
            orden.verify(cuentaRepositoryPort).acreditar(DESTINO, new BigDecimal("250000"));
            ArgumentCaptor<Transferencia> transferencia = ArgumentCaptor.forClass(Transferencia.class);
            orden.verify(transferenciaRepositoryPort).guardar(transferencia.capture());
            ArgumentCaptor<IdempotenciaTransferencia> registro = ArgumentCaptor.forClass(IdempotenciaTransferencia.class);
            orden.verify(idempotenciaRepositoryPort).guardar(registro.capture());

            assertThat(transferencia.getValue().fechaHoraUtc()).isEqualTo(AHORA);
            assertThat(transferencia.getValue().descripcion()).isEqualTo("Pago arriendo");
            assertThat(registro.getValue().requestHash()).isEqualTo(RealizarTransferenciaUseCase.huella(cmd));
            assertThat(registro.getValue().comprobante().transferenciaId()).isEqualTo(transferencia.getValue().id());
            assertThat(registro.getValue().creadoEnUtc()).isEqualTo(AHORA);
        }

        @Test
        void ejecutar_conCuentaDestinoBloqueada_debeAcreditarla() {
            // Arrange: el contrato solo rechaza el ORIGEN bloqueado; el glosario dice "no puede debitarse"
            sinRegistroIdempotencia();
            cuentasBloqueadas(
                    cuenta(ORIGEN, CLIENTE, "50000", EstadoCuenta.ACTIVA),
                    cuenta(DESTINO, CLIENTE, "0", EstadoCuenta.BLOQUEADA));
            when(transferenciaRepositoryPort.consultarMontoAcumuladoDia(ORIGEN, FECHA_CONTABLE))
                    .thenReturn(Mono.just(BigDecimal.ZERO));
            escriturasExitosas();
            when(idempotenciaRepositoryPort.guardar(any())).thenAnswer(inv -> Mono.just(inv.getArgument(0)));

            // Act
            Mono<ResultadoTransferencia> resultado = useCase.ejecutar(comando(ORIGEN, DESTINO, "1000"));

            // Assert
            StepVerifier.create(resultado)
                    .assertNext(r -> assertThat(r.comprobante().saldoDisponibleOrigen()).isEqualByComparingTo("49000"))
                    .verifyComplete();
            verify(cuentaRepositoryPort).acreditar(DESTINO, new BigDecimal("1000"));
        }

        @Test
        void ejecutar_cuandoAcumuladoMasMontoIgualAlTope_debePermitirTransferencia() {
            // Arrange
            sinRegistroIdempotencia();
            cuentasBloqueadas(
                    cuenta(ORIGEN, CLIENTE, "5000000", EstadoCuenta.ACTIVA),
                    cuenta(DESTINO, CLIENTE, "0", EstadoCuenta.ACTIVA));
            when(transferenciaRepositoryPort.consultarMontoAcumuladoDia(ORIGEN, FECHA_CONTABLE))
                    .thenReturn(Mono.just(new BigDecimal("9000000")));
            escriturasExitosas();
            when(idempotenciaRepositoryPort.guardar(any())).thenAnswer(inv -> Mono.just(inv.getArgument(0)));

            // Act
            Mono<ResultadoTransferencia> resultado = useCase.ejecutar(comando(ORIGEN, DESTINO, "1000000"));

            // Assert
            StepVerifier.create(resultado)
                    .assertNext(r -> assertThat(r.comprobante().monto()).isEqualByComparingTo("1000000"))
                    .verifyComplete();
        }

        @Test
        void ejecutar_despuesDelCorte_debeImputarAlSiguienteDiaHabil() {
            // Arrange: viernes 2026-12-11 20:30 en Bogotá → fecha contable lunes 2026-12-14
            Clock viernesNoche = Clock.fixed(Instant.parse("2026-12-12T01:30:00Z"), ZoneOffset.UTC);
            RealizarTransferenciaUseCase casoViernes = new RealizarTransferenciaUseCase(cuentaRepositoryPort,
                    transferenciaRepositoryPort, festivosPort, idempotenciaRepositoryPort, ejecutorTransaccional,
                    TOPE_DIARIO, viernesNoche);
            LocalDate lunes = LocalDate.parse("2026-12-14");
            sinRegistroIdempotencia();
            cuentasBloqueadas(
                    cuenta(ORIGEN, CLIENTE, "5000", EstadoCuenta.ACTIVA),
                    cuenta(DESTINO, CLIENTE, "0", EstadoCuenta.ACTIVA));
            when(transferenciaRepositoryPort.consultarMontoAcumuladoDia(ORIGEN, lunes)).thenReturn(Mono.just(BigDecimal.ZERO));
            escriturasExitosas();
            when(idempotenciaRepositoryPort.guardar(any())).thenAnswer(inv -> Mono.just(inv.getArgument(0)));

            // Act
            Mono<ResultadoTransferencia> resultado = casoViernes.ejecutar(comando(ORIGEN, DESTINO, "1000"));

            // Assert
            StepVerifier.create(resultado)
                    .assertNext(r -> assertThat(r.comprobante().fechaContable()).isEqualTo(lunes))
                    .verifyComplete();
        }
    }
}
