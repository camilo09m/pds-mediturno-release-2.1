package cl.losandes.mediturno.tarificacion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Set;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Descuentos: RN-TAR-07 (adulto mayor), RN-TAR-08 (convenio), RN-TAR-09 (exclusión mutua).
 */
class DescuentosTest {

    // Zona horaria fija
    private static final ZoneId ZONA = ZoneId.of("America/Santiago");
    // Rut del paciente
    private static final String RUT = "11.111.111-1";

    /**
     * Doble de prueba ("fake") de RepositorioConvenios.
     */
    static class RepoFake implements Convenios {
        private final Set<String> conConvenio;

        RepoFake(String... rutsConConvenio) {
            this.conConvenio = Set.of(rutsConConvenio);
        }

        @Override
        public boolean tieneConvenioVigente(String rut) {
            return conConvenio.contains(rut);
        }
    }

    /*
     * Escenario por defecto: tipo de previsión particular y especialidad de Medicina General
     * Es utilizado por los tests que no necesitan otra previsión ni especialidad.
     */
    private DetalleTarifa calcular(int edad, boolean tieneConvenio) {
        return calcular(edad, tieneConvenio, TipoPrevision.PARTICULAR, Especialidad.MEDICINA_GENERAL);
    }

    /*
     * Método que acepta cualquier previsión y cualquier especialidad.
     * 10:00 am, sin recargos
     */
    private DetalleTarifa calcular(int edad, boolean tieneConvenio, TipoPrevision tipoPrevision, Especialidad especialidad) {
        return calcular(edad, tieneConvenio, tipoPrevision, especialidad, null);
    }

    /*
     * Método que acepta cualquier previsión, cualquier especialidad 
     * y un tramo de fonasa
     * 10:00 am, sin recargos
     */
    private DetalleTarifa calcular(int edad, boolean tieneConvenio, TipoPrevision tipoPrevision,
            Especialidad especialidad, TramoFonasa tramo) {

        LocalDate atencion = LocalDate.of(2026, 3, 10);
        Clock reloj = Clock.fixed(LocalDate.of(2026, 1, 1).atStartOfDay(ZONA).toInstant(), ZONA);

        RepoFake repo;
        if (tieneConvenio) {
            repo = new RepoFake(RUT);
        } else {
            repo = new RepoFake();
        }

        TarificadorService tarificador = new TarificadorService(
            (Reloj) () -> java.time.LocalDateTime.now(reloj),
            repo);

        Paciente paciente = new Paciente(
            RUT,
            atencion.minusYears(edad),
            tipoPrevision,
            tramo);

        SolicitudTarificacion solicitud = new SolicitudTarificacion(
                paciente,
                especialidad,
                atencion.atTime(10, 0));

        return tarificador.calcular(solicitud);
    }

    @ParameterizedTest(name = "{0}: edad={1}, convenio={2}, {3}, {4} -> copago esperado {5}")
    @DisplayName("CU-07 y CU-09: descuentos de adulto mayor y convenio")
    @CsvSource({
            "CU-07, 70, false, PARTICULAR, MEDICINA_GENERAL, 22500",
            "CU-09, 40, true, PARTICULAR, MEDICINA_GENERAL, 21250"
    })
    void descuentosDeCopago(String idCaso, int edad, boolean tieneConvenio,
            TipoPrevision prevision, Especialidad especialidad, long esperado) {
        DetalleTarifa resultado = calcular(edad, tieneConvenio, prevision, especialidad);
        assertThat(resultado.copago()).isEqualTo(esperado);
    }

    @Test
    @DisplayName("CU-08: Isapre, con descuento de adulto mayor 10% (tope alcanzado)")
    void cu08_adultoMayorDescuenta10PorCientoDelCopagoIsapre() {
        DetalleTarifa resultado = calcular(70, false, TipoPrevision.ISAPRE, Especialidad.PSIQUIATRIA);
        assertThat(resultado.copago()).isEqualTo(22_500L);
    }

    @Test
    @DisplayName("CU-10: Isapre, con descuento por convenio empresa 15% (tope activado)")
    void cu10_convenioDescuenta15PorCientoDelCopagoIsapre() {
        DetalleTarifa resultado = calcular(40, true, TipoPrevision.ISAPRE, Especialidad.PSIQUIATRIA);
        assertThat(resultado.copago()).isEqualTo(21_250L);
    }

    @Test
    @DisplayName("CU-11: Particular, adulto mayor y convenio a la vez (exclusion mutua)")
    void cu11_adultoMayorConConvenioEmpresaDescuentoCopago() {
        DetalleTarifa resultado = calcular(70, true);
        assertThat(resultado.copago()).isEqualTo(21_250L);
    }

    @ParameterizedTest(name = "{0}: {1}, convenio -> copago esperado {2}")
    @DisplayName("CU-44 y CU-45: descuento de convenio con Fonasa e Isapre")
    @CsvSource({
            "CU-44, FONASA, 2125",
            "CU-45, ISAPRE, 8500"
    })
    void descuentosDeConvenioPorPrevision(String idCaso, TipoPrevision prevision, long esperado) {
        TramoFonasa tramo = prevision == TipoPrevision.FONASA ? TramoFonasa.B : null;
        DetalleTarifa resultado = calcular(40, true, prevision, Especialidad.MEDICINA_GENERAL, tramo);
        assertThat(resultado.copago()).isEqualTo(esperado);
    }

    @Test
    @Disabled("DEF-08: persiste en Release 2.1. Ver Bitacora de Defectos E3.")
    @DisplayName("CU-43 · rechaza una edad negativa por fecha de nacimiento posterior a la atención")
    void cu43_edadNegativa() {
        LocalDate fechaAtencion = LocalDate.of(2026, 3, 10);
        Clock reloj = Clock.fixed(LocalDate.of(2026, 1, 1).atStartOfDay(ZONA).toInstant(), ZONA);

        Paciente paciente = new Paciente(
                RUT,
                LocalDate.of(2027, 1, 1),
                TipoPrevision.PARTICULAR,
                null);
        SolicitudTarificacion solicitud = new SolicitudTarificacion(
                paciente,
                Especialidad.MEDICINA_GENERAL,
                fechaAtencion.atTime(10, 0));

        TarificadorService tarificador = new TarificadorService(
                (Reloj) () -> java.time.LocalDateTime.now(reloj),
                rut -> false);

        assertThatThrownBy(() -> tarificador.calcular(solicitud))
                .isInstanceOf(RuntimeException.class);
    }
}
