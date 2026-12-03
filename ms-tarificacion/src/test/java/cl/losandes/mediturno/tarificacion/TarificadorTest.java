package cl.losandes.mediturno.tarificacion;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Casos de uso de la matriz de pruebas: CU-01 a CU-03.
 */
class TarificadorTest {

    private static final ZoneId ZONA = ZoneId.of("America/Santiago");
    private static final String RUT = "11.111.111-1";
    private static final LocalDate FECHA_ATENCION = LocalDate.of(2026, 3, 10);

    private DetalleTarifa calcular(int edad, TipoPrevision prevision,
            TramoFonasa tramo, Especialidad especialidad) {
        Clock reloj = Clock.fixed(
                LocalDate.of(2026, 1, 1).atStartOfDay(ZONA).toInstant(), ZONA);
        Paciente paciente = new Paciente(
                RUT,
                FECHA_ATENCION.minusYears(edad),
                prevision,
                tramo);
        SolicitudTarificacion solicitud = new SolicitudTarificacion(
                paciente,
                especialidad,
                FECHA_ATENCION.atTime(10, 0));

        TarificadorService tarificador = new TarificadorService(
                (Reloj) () -> java.time.LocalDateTime.now(reloj),
                rut -> false);
        return tarificador.calcular(solicitud);
    }

    @Test
    @DisplayName("CU-01 · copago Fonasa B con adulto mayor en la frontera de 65 años")
    void copagoAdultoMayorEnFrontera() {
        DetalleTarifa resultado = calcular(65, TipoPrevision.FONASA,
                TramoFonasa.B, Especialidad.MEDICINA_GENERAL);

        assertThat(resultado.arancelBruto()).isEqualTo(25_000L);
        assertThat(resultado.bonificacion()).isEqualTo(22_500L);
        assertThat(resultado.montoDescuento()).isEqualTo(250L);
        assertThat(resultado.copago()).isEqualTo(2_250L);
    }

    @Test
    @DisplayName("CU-02 · copago Fonasa B sin descuento antes de la edad mínima")
    void copagoSinDescuentoAntesDeEdadMinima() {
        DetalleTarifa resultado = calcular(64, TipoPrevision.FONASA,
                TramoFonasa.B, Especialidad.MEDICINA_GENERAL);

        assertThat(resultado.bonificacion()).isEqualTo(22_500L);
        assertThat(resultado.montoDescuento()).isEqualTo(0L);
        assertThat(resultado.copago()).isEqualTo(2_500L);
    }

    @Test
    @DisplayName("CU-03 · copago particular con adulto mayor")
    void copagoParticularAdultoMayor() {
        DetalleTarifa resultado = calcular(65, TipoPrevision.PARTICULAR,
                null, Especialidad.MEDICINA_GENERAL);

        assertThat(resultado.bonificacion()).isEqualTo(0L);
        assertThat(resultado.montoDescuento()).isEqualTo(2_500L);
        assertThat(resultado.copago()).isEqualTo(22_500L);
    }
}
