package com.bancocordillera.transfers.domain.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@DisplayName("CalculadoraFechaContable")
class CalculadoraFechaContableTest {

    private static final Set<LocalDate> FESTIVOS = Set.of(
            LocalDate.parse("2026-12-08"),
            LocalDate.parse("2026-12-25")
    );

    @ParameterizedTest(name = "{2}: {0} UTC -> {1}")
    @CsvSource({
            "2026-12-10T15:00:00Z, 2026-12-10, jueves 10:00 Bogotá antes del corte",
            "2026-12-11T00:59:00Z, 2026-12-10, jueves 19:59 Bogotá antes del corte",
            "2026-12-11T01:00:00Z, 2026-12-11, jueves 20:00 Bogotá exactamente en el corte",
            "2026-12-12T01:30:00Z, 2026-12-14, viernes 20:30 Bogotá pasa al lunes",
            "2026-12-12T15:00:00Z, 2026-12-14, sábado pasa al lunes",
            "2026-12-13T15:00:00Z, 2026-12-14, domingo pasa al lunes",
            "2026-12-08T15:00:00Z, 2026-12-09, festivo pasa al siguiente día hábil",
            "2026-12-08T01:40:00Z, 2026-12-09, lunes después del corte cae en festivo",
            "2026-12-25T02:00:00Z, 2026-12-28, Nochebuena después del corte salta festivo y fin de semana"
    })
    void calcular_conFechaYFestivos_debeRetornarFechaContableHabil(
            String fechaHoraUtc, String fechaEsperada, String escenario) {
        // Arrange
        Instant instante = Instant.parse(fechaHoraUtc);

        // Act
        LocalDate resultado = CalculadoraFechaContable.calcular(instante, FESTIVOS);

        // Assert
        assertThat(resultado).isEqualTo(LocalDate.parse(fechaEsperada));
    }

    @Test
    @DisplayName("Con festivos nulos se consideran solo los fines de semana")
    void calcular_cuandoFestivosNulos_debeIgnorarFestivos() {
        // Arrange
        Instant martesFestivo = Instant.parse("2026-12-08T15:00:00Z");

        // Act
        LocalDate resultado = CalculadoraFechaContable.calcular(martesFestivo, null);

        // Assert
        assertThat(resultado).isEqualTo(LocalDate.parse("2026-12-08"));
    }

    @Test
    @DisplayName("La fecha/hora UTC es obligatoria")
    void calcular_cuandoInstanteNulo_debeLanzarNullPointerException() {
        // Arrange
        Set<LocalDate> festivos = Set.of();

        // Act & Assert
        assertThatThrownBy(() -> CalculadoraFechaContable.calcular(null, festivos))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("obligatoria");
    }
}
