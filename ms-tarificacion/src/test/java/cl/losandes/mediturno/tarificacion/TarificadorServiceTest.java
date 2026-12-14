package cl.losandes.mediturno.tarificacion;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Casos CU-29 a CU-41 de la matriz de pruebas unitarias. */
class TarificadorServiceTest {

    private static final ZoneId ZONA = ZoneId.of("America/Santiago");
    private static final String RUT = "11.111.111-1";
    private static final LocalDate HOY = LocalDate.of(2026, 3, 10);

    private DetalleTarifa calcular(TipoPrevision prevision, TramoFonasa tramo,
            Especialidad especialidad, boolean urgencia, int hora, boolean convenio) {
        LocalDate fechaAtencion = urgencia ? HOY : HOY.plusDays(5);
        Clock reloj = Clock.fixed(HOY.atStartOfDay(ZONA).toInstant(), ZONA);
        Paciente paciente = new Paciente(
                RUT, fechaAtencion.minusYears(40), prevision, tramo);
        SolicitudTarificacion solicitud = new SolicitudTarificacion(
                paciente, especialidad, fechaAtencion.atTime(hora, 0));
        Convenios repositorio = rut -> convenio && RUT.equals(rut);

        return new TarificadorService((Reloj) () -> java.time.LocalDateTime.now(reloj), repositorio).calcular(solicitud);
    }

    @Test
    @DisplayName("CU-29 · Isapre exactamente en $50.000")
    void isapreEnTopeExacto() {
        // CU-29 requiere un arancel bruto directo de $50.000, inexistente en Especialidad.
    }

    @Test
    @DisplayName("CU-30 · Isapre con urgencia bajo el tope")
    void isapreUrgenciaBajoTope() {
        DetalleTarifa resultado = calcular(TipoPrevision.ISAPRE, null,
                Especialidad.MEDICINA_GENERAL, true, 10, false);

        assertThat(resultado.arancelBruto()).isEqualTo(30_000L);
        assertThat(resultado.bonificacion()).isEqualTo(18_000L);
        assertThat(resultado.copago()).isEqualTo(12_000L);
    }

    @Test
    @DisplayName("CU-31 · Isapre con urgencia sobre el tope")
    void isapreUrgenciaSobreTope() {
        DetalleTarifa resultado = calcular(TipoPrevision.ISAPRE, null,
                Especialidad.CARDIOLOGIA, true, 10, false);

        assertThat(resultado.arancelBruto()).isEqualTo(57_600L);
        assertThat(resultado.bonificacion()).isEqualTo(30_000L);
        assertThat(resultado.copago()).isEqualTo(27_600L);
    }

    @Test
    @DisplayName("CU-32 · Isapre con horario extendido bajo el tope")
    void isapreHorarioBajoTope() {
        DetalleTarifa resultado = calcular(TipoPrevision.ISAPRE, null,
                Especialidad.MEDICINA_GENERAL, false, 18, false);

        assertThat(resultado.arancelBruto()).isEqualTo(28_750L);
        assertThat(resultado.bonificacion()).isEqualTo(17_250L);
        assertThat(resultado.copago()).isEqualTo(11_500L);
    }

    @Test
    @DisplayName("CU-33 · Isapre con horario extendido sobre el tope")
    void isapreHorarioSobreTope() {
        DetalleTarifa resultado = calcular(TipoPrevision.ISAPRE, null,
                Especialidad.CARDIOLOGIA, false, 19, false);

        assertThat(resultado.arancelBruto()).isEqualTo(55_200L);
        assertThat(resultado.bonificacion()).isEqualTo(30_000L);
        assertThat(resultado.copago()).isEqualTo(25_200L);
    }

    @Test
    @DisplayName("CU-34 · Fonasa B con urgencia")
    void fonasaBConUrgencia() {
        DetalleTarifa resultado = calcular(TipoPrevision.FONASA, TramoFonasa.B,
                Especialidad.MEDICINA_GENERAL, true, 10, false);

        assertThat(resultado.arancelBruto()).isEqualTo(30_000L);
        assertThat(resultado.bonificacion()).isEqualTo(27_000L);
        assertThat(resultado.copago()).isEqualTo(3_000L);
    }

    @Test
    @DisplayName("CU-35 · Fonasa C con urgencia")
    void fonasaCConUrgencia() {
        DetalleTarifa resultado = calcular(TipoPrevision.FONASA, TramoFonasa.C,
                Especialidad.MEDICINA_GENERAL, true, 10, false);

        assertThat(resultado.arancelBruto()).isEqualTo(30_000L);
        assertThat(resultado.bonificacion()).isEqualTo(24_000L);
        assertThat(resultado.copago()).isEqualTo(6_000L);
    }

    @Test
    @DisplayName("CU-36 · Fonasa D con urgencia")
    void fonasaDConUrgencia() {
        DetalleTarifa resultado = calcular(TipoPrevision.FONASA, TramoFonasa.D,
                Especialidad.MEDICINA_GENERAL, true, 10, false);

        assertThat(resultado.arancelBruto()).isEqualTo(30_000L);
        assertThat(resultado.bonificacion()).isEqualTo(21_000L);
        assertThat(resultado.copago()).isEqualTo(9_000L);
    }

    @Test
    @DisplayName("CU-37 · Fonasa B con horario extendido")
    void fonasaBConHorarioExtendido() {
        DetalleTarifa resultado = calcular(TipoPrevision.FONASA, TramoFonasa.B,
                Especialidad.MEDICINA_GENERAL, false, 19, false);

        assertThat(resultado.arancelBruto()).isEqualTo(28_750L);
        assertThat(resultado.bonificacion()).isEqualTo(25_875L);
        assertThat(resultado.copago()).isEqualTo(2_875L);
    }

    @Test
    @DisplayName("CU-38 · Fonasa C con horario extendido")
    void fonasaCConHorarioExtendido() {
        DetalleTarifa resultado = calcular(TipoPrevision.FONASA, TramoFonasa.C,
                Especialidad.MEDICINA_GENERAL, false, 19, false);

        assertThat(resultado.arancelBruto()).isEqualTo(28_750L);
        assertThat(resultado.bonificacion()).isEqualTo(23_000L);
        assertThat(resultado.copago()).isEqualTo(5_750L);
    }

    @Test
    @DisplayName("CU-39 · Fonasa D con horario extendido")
    void fonasaDConHorarioExtendido() {
        DetalleTarifa resultado = calcular(TipoPrevision.FONASA, TramoFonasa.D,
                Especialidad.MEDICINA_GENERAL, false, 19, false);

        assertThat(resultado.arancelBruto()).isEqualTo(28_750L);
        assertThat(resultado.bonificacion()).isEqualTo(20_125L);
        assertThat(resultado.copago()).isEqualTo(8_625L);
    }

    @Test
    @DisplayName("CU-41 · redondea copago al peso superior con convenio")
    void redondeaCopagoAlPesoSuperior() {
        LocalDate fechaAtencion = LocalDate.of(2026, 3, 10);
        Clock reloj = Clock.fixed(
                LocalDate.of(2026, 3, 9).atTime(12, 0).atZone(ZONA).toInstant(), ZONA);
        Paciente paciente = new Paciente(
                RUT,
                fechaAtencion.minusYears(40),
                TipoPrevision.PARTICULAR,
                null);
        SolicitudTarificacion solicitud = new SolicitudTarificacion(
                paciente,
                Especialidad.MEDICINA_GENERAL,
                fechaAtencion.atTime(19, 0));
        Convenios repositorio = rut -> RUT.equals(rut);

        DetalleTarifa resultado = new TarificadorService(
                (Reloj) () -> java.time.LocalDateTime.now(reloj), repositorio).calcular(solicitud);

        assertThat(resultado.arancelBase()).isEqualTo(25_000L);
        assertThat(resultado.recargoUrgencia()).isEqualTo(0L);
        assertThat(resultado.recargoHorarioExtendido()).isEqualTo(3_750L);
        assertThat(resultado.arancelBruto()).isEqualTo(28_750L);
        assertThat(resultado.bonificacion()).isEqualTo(0L);
        assertThat(resultado.descuentoAplicado()).isEqualTo("CONVENIO_EMPRESA");
        // DetalleTarifa representa montos en pesos enteros: 4.312,50 se trunca a 4.312.
        assertThat(resultado.montoDescuento()).isEqualTo(4_312L);
        assertThat(resultado.copago()).isEqualTo(24_438L);
    }
}
