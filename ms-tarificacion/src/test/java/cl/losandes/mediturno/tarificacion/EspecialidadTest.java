package cl.losandes.mediturno.tarificacion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Arancel base por especialidad: RN-TAR-01.
 */
class EspecialidadTest {

    private static final ZoneId ZONA = ZoneId.of("America/Santiago");
    private static final String RUT = "11.111.111-1";

    /*
     * Escenario fijo: paciente Particular, 40 años, sin recargos, sin convenio.
     * Lo que varía es la especialidad. Sin bonificación ni descuentos, el copago
     * final debería ser igual al arancel base.
     */
    private DetalleTarifa calcular(Especialidad especialidad) {
        LocalDate atencion = LocalDate.of(2026, 3, 10);
        Clock reloj = Clock.fixed(LocalDate.of(2026, 1, 1).atStartOfDay(ZONA).toInstant(), ZONA);

        Paciente paciente = new Paciente(RUT, atencion.minusYears(40), TipoPrevision.PARTICULAR, null);
        SolicitudTarificacion solicitud = new SolicitudTarificacion(
                paciente, especialidad, atencion.atTime(10, 0));

        TarificadorService tarificador = new TarificadorService(
                (Reloj) () -> java.time.LocalDateTime.now(reloj),
                rut -> false);

        return tarificador.calcular(solicitud);
    }

    @ParameterizedTest(name = "{0}: {1}, arancel base {2}")
    @DisplayName("CU-12 a CU-16: arancel base por especialidad")
    @CsvSource({
            "CU-12, MEDICINA_GENERAL, 25000",
            "CU-13, NUTRICION, 28000",
            "CU-14, PEDIATRIA, 32000",
            "CU-15, CARDIOLOGIA, 48000",
            "CU-16, PSIQUIATRIA, 55000"
    })
    void arancelBasePorEspecialidad(String idCaso, Especialidad especialidad, long esperado) {
        DetalleTarifa resultado = calcular(especialidad);
        assertThat(resultado.arancelBase()).isEqualTo(esperado);
        assertThat(resultado.copago()).isEqualTo(esperado);
    }

    @Test
    @DisplayName("CU-17: especialidad null lanza NullPointerException")
    void cu17_especialidadNulaFalla() {
        assertThatThrownBy(() -> calcular(null))
                .isInstanceOf(NullPointerException.class);
    }
}
