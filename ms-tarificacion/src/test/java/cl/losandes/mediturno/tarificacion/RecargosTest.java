package cl.losandes.mediturno.tarificacion;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Recargos: RN-TAR-05 (urgencia), RN-TAR-06 (horario extendido).
 */
class RecargosTest {

    private static final ZoneId ZONA = ZoneId.of("America/Santiago");
    private static final String RUT = "11.111.111-1";

    /*
     * Escenario fijo: paciente Fonasa tramo A (100% bonificación), 40 años,
     * Medicina General, sin convenio. Lo que varía es la fecha/hora de atención,
     * para activar o no cada recargo.
     */
    private DetalleTarifa calcular(boolean recargoUrgencia, boolean recargoHorarioExtendido) {
        LocalDate hoy = LocalDate.of(2026, 1, 1);
        Clock reloj = Clock.fixed(hoy.atStartOfDay(ZONA).toInstant(), ZONA);

        // hoy+5 cae martes, evitando sábado (DEF-04) y domingo
        LocalDate fechaAtencion = recargoUrgencia ? hoy : hoy.plusDays(5);
        int hora = recargoHorarioExtendido ? 19 : 10;

        Paciente paciente = new Paciente(RUT, fechaAtencion.minusYears(40), TipoPrevision.FONASA, TramoFonasa.A);
        SolicitudTarificacion solicitud = new SolicitudTarificacion(
                paciente, Especialidad.MEDICINA_GENERAL, fechaAtencion.atTime(hora, 0));

        TarificadorService tarificador = new TarificadorService(
                (Reloj) () -> java.time.LocalDateTime.now(reloj),
                rut -> false);

        return tarificador.calcular(solicitud);
    }

    @Test
    @DisplayName("CU-19: recargo de urgencia")
    void cu19_recargoUrgencia() {
        DetalleTarifa resultado = calcular(true, false);
        // arancel bruto = 25.000 + 20% = 30.000, tramo A bonifica 100%
        assertThat(resultado.bonificacion()).isEqualTo(30_000L);
        assertThat(resultado.copago()).isEqualTo(0L);
    }

    @Test
    @DisplayName("CU-20: recargo de horario extendido")
    void cu20_recargoHorarioExtendido() {
        DetalleTarifa resultado = calcular(false, true);
        // arancel bruto = 25.000 + 15% = 28.750, tramo A bonifica 100%
        assertThat(resultado.bonificacion()).isEqualTo(28_750L);
        assertThat(resultado.copago()).isEqualTo(0L);
    }

    @Test
    @DisplayName("CU-42: sábado no revisado (DEF-04)")
    void cu42_atencionEnSabado() {
        LocalDate sabado = LocalDate.of(2026, 1, 3);
        Clock reloj = Clock.fixed(LocalDate.of(2026, 1, 1).atStartOfDay(ZONA).toInstant(), ZONA);

        Paciente paciente = new Paciente(RUT, sabado.minusYears(40), TipoPrevision.FONASA, TramoFonasa.A);
        SolicitudTarificacion solicitud = new SolicitudTarificacion(
                paciente, Especialidad.MEDICINA_GENERAL, sabado.atTime(10, 0));

        TarificadorService tarificador = new TarificadorService(
                (Reloj) () -> java.time.LocalDateTime.now(reloj),
                rut -> false);

        DetalleTarifa resultado = tarificador.calcular(solicitud);

        // RN-TAR-06 dice "18:00 o sábado", por lo que el arancel bruto debería ser 25.000 + 15% = 28.750
        // El código solo revisa la hora, así que da 25.000 -> DEF-04
        assertThat(resultado.bonificacion()).isEqualTo(28_750L);
    }
}
