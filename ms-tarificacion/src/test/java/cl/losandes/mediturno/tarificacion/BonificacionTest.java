package cl.losandes.mediturno.tarificacion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Bonificación por tramo Fonasa: RN-TAR-02.
 */
class BonificacionTest {

    private static final ZoneId ZONA = ZoneId.of("America/Santiago");
    private static final String RUT = "11.111.111-1";

    /*
     * Escenario fijo: paciente Fonasa de 40 años (no adulto mayor), sin convenio,
     * Medicina General, 10:00 am, sin recargos. Lo único que varía es el tramo.
     */
    private DetalleTarifa calcular(TramoFonasa tramo) {
        LocalDate atencion = LocalDate.of(2026, 3, 10);
        Clock reloj = Clock.fixed(LocalDate.of(2026, 1, 1).atStartOfDay(ZONA).toInstant(), ZONA);

        Paciente paciente = new Paciente(RUT, atencion.minusYears(40), TipoPrevision.FONASA, tramo);
        SolicitudTarificacion solicitud = new SolicitudTarificacion(
                paciente, Especialidad.MEDICINA_GENERAL, atencion.atTime(10, 0));

        TarificadorService tarificador = new TarificadorService(
                (Reloj) () -> java.time.LocalDateTime.now(reloj),
                rut -> false);

        return tarificador.calcular(solicitud);
    }

    private DetalleTarifa calcularPorPrevision(TipoPrevision prevision, Especialidad especialidad) {
        LocalDate atencion = LocalDate.of(2026, 3, 10);
        Clock reloj = Clock.fixed(LocalDate.of(2026, 1, 1).atStartOfDay(ZONA).toInstant(), ZONA);

        Paciente paciente = new Paciente(RUT, atencion.minusYears(40), prevision, null);
        SolicitudTarificacion solicitud = new SolicitudTarificacion(
                paciente, especialidad, atencion.atTime(10, 0));

        TarificadorService tarificador = new TarificadorService(
                (Reloj) () -> java.time.LocalDateTime.now(reloj),
                rut -> false);

        return tarificador.calcular(solicitud);
    }

    @ParameterizedTest(name = "{0}: tramo {1}, bonificación esperada {2}")
    @DisplayName("CU-18, CU-24, CU-25: bonificación por tramo Fonasa")
    @CsvSource({
            "CU-18, A, 25000",
            "CU-24, B, 22500",
            "CU-25, C, 20000"
    })
    void bonificacionPorTramo(String idCaso, TramoFonasa tramo, long esperado) {
        DetalleTarifa resultado = calcular(tramo);
        assertThat(resultado.bonificacion()).isEqualTo(esperado);
    }

    @Test
    @DisplayName("CU-26: Fonasa tramo D, bonificación 70% (RN-TAR-02)")
    void cu26_bonificacionTramoD() {
        DetalleTarifa resultado = calcular(TramoFonasa.D);
        assertThat(resultado.bonificacion()).isEqualTo(17_500L);
    }

    @ParameterizedTest(name = "{0}: {1} {2}, bonificación esperada {3}")
    @DisplayName("CU-04, CU-06: bonificación Isapre y Particular")
    @CsvSource({
            "CU-04, ISAPRE, MEDICINA_GENERAL, 15000",
            "CU-06, PARTICULAR, MEDICINA_GENERAL, 0"
    })
    void bonificacionPorPrevision(String idCaso, TipoPrevision prevision, Especialidad especialidad, long esperado) {
        DetalleTarifa resultado = calcularPorPrevision(prevision, especialidad);
        assertThat(resultado.bonificacion()).isEqualTo(esperado);
    }

    @Test
    @DisplayName("CU-05: Isapre, bonificación sobre el tope")
    void cu05_bonificacionIsapreSobreTope() {
        DetalleTarifa resultado = calcularPorPrevision(TipoPrevision.ISAPRE, Especialidad.PSIQUIATRIA);
        assertThat(resultado.bonificacion()).isEqualTo(30_000L);
    }

    @Test
    @DisplayName("CU-27: Fonasa sin tramo (tramo null) lanza NullPointerException")
    void cu27_fonasaSinTramoFalla() {
        LocalDate atencion = LocalDate.of(2026, 3, 10);
        Clock reloj = Clock.fixed(LocalDate.of(2026, 1, 1).atStartOfDay(ZONA).toInstant(), ZONA);

        Paciente paciente = new Paciente(RUT, atencion.minusYears(40), TipoPrevision.FONASA, null);
        SolicitudTarificacion solicitud = new SolicitudTarificacion(
                paciente, Especialidad.MEDICINA_GENERAL, atencion.atTime(10, 0));

        TarificadorService tarificador = new TarificadorService(
                (Reloj) () -> java.time.LocalDateTime.now(reloj),
                rut -> false);

        assertThatThrownBy(() -> tarificador.calcular(solicitud))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("CU-28: tramo presente pero previsión no es Fonasa, se ignora")
    void cu28_tramoIgnoradoSiNoEsFonasa() {
        LocalDate atencion = LocalDate.of(2026, 3, 10);
        Clock reloj = Clock.fixed(LocalDate.of(2026, 1, 1).atStartOfDay(ZONA).toInstant(), ZONA);

        Paciente paciente = new Paciente(RUT, atencion.minusYears(40), TipoPrevision.PARTICULAR, TramoFonasa.A);
        SolicitudTarificacion solicitud = new SolicitudTarificacion(
                paciente, Especialidad.MEDICINA_GENERAL, atencion.atTime(10, 0));

        TarificadorService tarificador = new TarificadorService(
                (Reloj) () -> java.time.LocalDateTime.now(reloj),
                rut -> false);

        DetalleTarifa resultado = tarificador.calcular(solicitud);
        assertThat(resultado.bonificacion()).isEqualTo(0L);
    }
}
