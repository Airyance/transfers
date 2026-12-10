package com.bancocordillera.transfers.application.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bancocordillera.transfers.application.port.CuentaRepositoryPort;
import com.bancocordillera.transfers.application.port.FestivosPort;
import com.bancocordillera.transfers.application.port.TransferenciaRepositoryPort;
import com.bancocordillera.transfers.application.usecase.ConsultarCuentasUseCase.CuentaConTope;
import com.bancocordillera.transfers.domain.model.Cuenta;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
@DisplayName("ConsultarCuentasUseCase")
class ConsultarCuentasUseCaseTest {

    private static final BigDecimal TOPE = new BigDecimal("10000000");
    /** Miércoles 2026-12-09 10:00 en Bogotá. */
    private static final Clock RELOJ = Clock.fixed(Instant.parse("2026-12-09T15:00:00Z"), ZoneOffset.UTC);
    private static final LocalDate FECHA_CONTABLE = LocalDate.parse("2026-12-09");

    @Mock
    private CuentaRepositoryPort cuentaRepositoryPort;
    @Mock
    private TransferenciaRepositoryPort transferenciaRepositoryPort;
    @Mock
    private FestivosPort festivosPort;

    private ConsultarCuentasUseCase useCase;

    @BeforeEach
    void setUp() {
        useCase = new ConsultarCuentasUseCase(cuentaRepositoryPort, transferenciaRepositoryPort, festivosPort, TOPE, RELOJ);
    }

    private static Cuenta cuenta(String id) {
        return new Cuenta(id, "CLI-0007", "AHORROS", "Alias", "045712094821",
                new BigDecimal("7850000.00"), Cuenta.EstadoCuenta.ACTIVA);
    }

    @Test
    void constructor_conRelojNulo_debeLanzarNullPointerException() {
        // Arrange
        Clock relojNulo = null;

        // Act & Assert
        assertThatThrownBy(() -> new ConsultarCuentasUseCase(
                cuentaRepositoryPort, transferenciaRepositoryPort, festivosPort, TOPE, relojNulo))
                .isInstanceOf(NullPointerException.class);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   "})
    void ejecutar_conClienteIdInvalido_debeEmitirErrorSinConsultar(String clienteId) {
        // Arrange: clienteId inválido provisto por el parámetro

        // Act
        Flux<CuentaConTope> resultado = useCase.ejecutar(clienteId);

        // Assert
        StepVerifier.create(resultado)
                .expectErrorSatisfies(e -> assertThat(e)
                        .isInstanceOf(IllegalArgumentException.class)
                        .hasMessageContaining("obligatorio"))
                .verify();
        verifyNoInteractions(cuentaRepositoryPort, transferenciaRepositoryPort, festivosPort);
    }

    @Test
    void ejecutar_conCuentas_debeCalcularTopeDisponibleEnLaFechaContableVigente() {
        // Arrange: ejemplo del contrato 4.2 (7.500.000 ya transferidos el 2026-12-09 → tope 2.500.000)
        when(festivosPort.obtenerFestivos()).thenReturn(Mono.just(Set.of(LocalDate.parse("2026-12-08"))));
        when(cuentaRepositoryPort.buscarPorClienteId("CLI-0007")).thenReturn(Flux.just(cuenta("CTA-7Q2M")));
        when(transferenciaRepositoryPort.consultarMontoAcumuladoDia("CTA-7Q2M", FECHA_CONTABLE))
                .thenReturn(Mono.just(new BigDecimal("7500000")));

        // Act
        Flux<CuentaConTope> resultado = useCase.ejecutar("  CLI-0007 ");

        // Assert
        StepVerifier.create(resultado)
                .assertNext(item -> {
                    assertThat(item.cuenta().id()).isEqualTo("CTA-7Q2M");
                    assertThat(item.fechaContable()).isEqualTo(FECHA_CONTABLE);
                    assertThat(item.topeDisponible()).isEqualByComparingTo("2500000");
                })
                .verifyComplete();
        verify(cuentaRepositoryPort).buscarPorClienteId("CLI-0007");
    }

    @Test
    void ejecutar_cuandoAcumuladoSuperaTope_debeRetornarTopeCero() {
        // Arrange
        when(festivosPort.obtenerFestivos()).thenReturn(Mono.empty());
        when(cuentaRepositoryPort.buscarPorClienteId("CLI-0007")).thenReturn(Flux.just(cuenta("CTA-1")));
        when(transferenciaRepositoryPort.consultarMontoAcumuladoDia("CTA-1", FECHA_CONTABLE))
                .thenReturn(Mono.just(new BigDecimal("12000000")));

        // Act
        Flux<CuentaConTope> resultado = useCase.ejecutar("CLI-0007");

        // Assert
        StepVerifier.create(resultado)
                .assertNext(item -> assertThat(item.topeDisponible()).isEqualByComparingTo(BigDecimal.ZERO))
                .verifyComplete();
    }

    @Test
    void ejecutar_conVariasCuentas_debeConservarElOrdenDelRepositorio() {
        // Arrange: la primera consulta de acumulado tarda más que la segunda
        when(festivosPort.obtenerFestivos()).thenReturn(Mono.just(Set.of()));
        when(cuentaRepositoryPort.buscarPorClienteId("CLI-0007"))
                .thenReturn(Flux.just(cuenta("CTA-A"), cuenta("CTA-B")));
        when(transferenciaRepositoryPort.consultarMontoAcumuladoDia("CTA-A", FECHA_CONTABLE))
                .thenReturn(Mono.just(BigDecimal.ZERO).delayElement(java.time.Duration.ofMillis(50)));
        when(transferenciaRepositoryPort.consultarMontoAcumuladoDia("CTA-B", FECHA_CONTABLE))
                .thenReturn(Mono.empty());

        // Act
        Flux<String> ids = useCase.ejecutar("CLI-0007").map(item -> item.cuenta().id());

        // Assert
        StepVerifier.create(ids)
                .expectNext("CTA-A", "CTA-B")
                .verifyComplete();
    }

    @Test
    void ejecutar_cuandoClienteSinCuentas_debeCompletarVacio() {
        // Arrange
        when(festivosPort.obtenerFestivos()).thenReturn(Mono.just(Set.of()));
        when(cuentaRepositoryPort.buscarPorClienteId("CLI-9999")).thenReturn(Flux.empty());

        // Act
        Flux<CuentaConTope> resultado = useCase.ejecutar("CLI-9999");

        // Assert
        StepVerifier.create(resultado).verifyComplete();
    }
}
