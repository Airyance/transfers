package com.bancocordillera.transfers.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bancocordillera.transfers.domain.model.Cuenta.EstadoCuenta;
import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("Cuenta")
class CuentaTest {

    private static Cuenta cuenta(String saldo, EstadoCuenta estado) {
        return new Cuenta("CTA-1", "CLI-1", "AHORROS", "Principal", "045712094821",
                new BigDecimal(saldo), estado);
    }

    @Nested
    @DisplayName("Construcción")
    class Construccion {

        @Test
        void constructor_conDatosValidos_debeCrearCuenta() {
            // Arrange & Act
            Cuenta cuenta = cuenta("1000", EstadoCuenta.ACTIVA);

            // Assert
            assertThat(cuenta.id()).isEqualTo("CTA-1");
            assertThat(cuenta.saldoDisponible()).isEqualByComparingTo("1000");
        }

        @Test
        void constructor_conSaldoCero_debeSerPermitido() {
            // Arrange & Act
            Cuenta cuenta = cuenta("0", EstadoCuenta.ACTIVA);

            // Assert
            assertThat(cuenta.saldoDisponible()).isEqualByComparingTo(BigDecimal.ZERO);
        }

        @Test
        void constructor_conSaldoNegativo_debeLanzarIllegalArgumentException() {
            // Arrange
            BigDecimal saldoNegativo = new BigDecimal("-1");

            // Act & Assert
            assertThatThrownBy(() -> new Cuenta("CTA-1", "CLI-1", "AHORROS", "A", "123456",
                    saldoNegativo, EstadoCuenta.ACTIVA))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("negativo");
        }

        @Test
        void constructor_conIdNulo_debeLanzarNullPointerException() {
            // Arrange
            BigDecimal saldo = BigDecimal.TEN;

            // Act & Assert
            assertThatThrownBy(() -> new Cuenta(null, "CLI-1", "AHORROS", "A", "123456",
                    saldo, EstadoCuenta.ACTIVA))
                    .isInstanceOf(NullPointerException.class);
        }
    }

    @Nested
    @DisplayName("numeroEnmascarado")
    class NumeroEnmascarado {

        @Test
        void numeroEnmascarado_conNumeroLargo_debeMostrarUltimosCuatro() {
            // Arrange
            Cuenta cuenta = cuenta("10", EstadoCuenta.ACTIVA);

            // Act
            String resultado = cuenta.numeroEnmascarado();

            // Assert
            assertThat(resultado).isEqualTo("••••4821");
        }

        @Test
        void numeroEnmascarado_conNumeroDeCuatroDigitos_debeMostrarNumeroCompleto() {
            // Arrange
            Cuenta cuenta = new Cuenta("CTA-1", "CLI-1", "AHORROS", "A", "1234",
                    BigDecimal.TEN, EstadoCuenta.ACTIVA);

            // Act
            String resultado = cuenta.numeroEnmascarado();

            // Assert
            assertThat(resultado).isEqualTo("••••1234");
        }
    }

    @Nested
    @DisplayName("debitar / acreditar")
    class Operaciones {

        @Test
        void debitar_conSaldoSuficiente_debeRetornarNuevaCuentaSinMutarOriginal() {
            // Arrange
            Cuenta original = cuenta("1000", EstadoCuenta.ACTIVA);

            // Act
            Cuenta debitada = original.debitar(new BigDecimal("400"));

            // Assert
            assertThat(debitada.saldoDisponible()).isEqualByComparingTo("600");
            assertThat(original.saldoDisponible()).isEqualByComparingTo("1000");
        }

        @Test
        void debitar_conMontoIgualAlSaldo_debeDejarSaldoEnCero() {
            // Arrange
            Cuenta original = cuenta("1000", EstadoCuenta.ACTIVA);

            // Act
            Cuenta debitada = original.debitar(new BigDecimal("1000"));

            // Assert
            assertThat(debitada.saldoDisponible()).isEqualByComparingTo(BigDecimal.ZERO);
        }

        @Test
        void debitar_conSaldoInsuficiente_debeLanzarIllegalStateException() {
            // Arrange
            Cuenta original = cuenta("100", EstadoCuenta.ACTIVA);

            // Act & Assert
            assertThatThrownBy(() -> original.debitar(new BigDecimal("101")))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Saldo insuficiente");
        }

        @Test
        void debitar_conCuentaBloqueada_debeLanzarIllegalStateException() {
            // Arrange
            Cuenta bloqueada = cuenta("1000", EstadoCuenta.BLOQUEADA);

            // Act & Assert
            assertThatThrownBy(() -> bloqueada.debitar(BigDecimal.ONE))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("no está activa");
        }

        @ParameterizedTest
        @NullSource
        @ValueSource(strings = {"0", "-5"})
        void acreditar_conMontoNoPositivo_debeLanzarIllegalArgumentException(String monto) {
            // Arrange
            Cuenta cuenta = cuenta("1000", EstadoCuenta.ACTIVA);
            BigDecimal valor = monto == null ? null : new BigDecimal(monto);

            // Act & Assert
            assertThatThrownBy(() -> cuenta.acreditar(valor))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("mayor que cero");
        }

        @Test
        void acreditar_aCuentaBloqueada_debeSumarAlSaldo() {
            // Arrange: el bloqueo solo impide debitar (glosario del contrato)
            Cuenta bloqueada = cuenta("1000", EstadoCuenta.BLOQUEADA);

            // Act
            Cuenta acreditada = bloqueada.acreditar(new BigDecimal("250"));

            // Assert
            assertThat(acreditada.saldoDisponible()).isEqualByComparingTo("1250");
            assertThat(acreditada.estado()).isEqualTo(EstadoCuenta.BLOQUEADA);
        }

        @Test
        void acreditar_conMontoValido_debeSumarAlSaldo() {
            // Arrange
            Cuenta original = cuenta("1000", EstadoCuenta.ACTIVA);

            // Act
            Cuenta acreditada = original.acreditar(new BigDecimal("250"));

            // Assert
            assertThat(acreditada.saldoDisponible()).isEqualByComparingTo("1250");
            assertThat(acreditada.id()).isEqualTo(original.id());
        }
    }
}
