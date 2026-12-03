package cl.losandes.mediturno.tarificacion;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

import net.jqwik.api.Label;
import org.junit.jupiter.api.Disabled;

/**
 * Propiedades invariantes: PR-01 a PR-05.
 */
class TarificadorPropertiesTest {

    private static final String RUT = "11.111.111-1";

    // Generador de especialidades reales
    @Provide
    Arbitrary<Especialidad> especialidades() {
        return Arbitraries.of(Especialidad.values());
    }

    // Generador de previsiones
    @Provide
    Arbitrary<TipoPrevision> previsiones() {
        return Arbitraries.of(TipoPrevision.values());
    }

    // Generador de tramos de fonasa
    @Provide
    Arbitrary<TramoFonasa> tramos() {
        return Arbitraries.of(TramoFonasa.values());
    }

    // Generador de booleanos
    @Provide
    Arbitrary<Boolean> booleanos() {
        return Arbitraries.of(true, false);
    }

    // Generador de edades
    @Provide
    Arbitrary<Integer> edades() {
        return Arbitraries.integers().between(0, 120);
    }

    // Generador de horas
    @Provide
    Arbitrary<Integer> horas() {
        return Arbitraries.integers().between(0, 23);
    }

    @Property
    @Label("PR-01: el copago nunca excede el arancel bruto")
    void copagoAcotado(
            @ForAll("especialidades") Especialidad especialidad,
            @ForAll("previsiones") TipoPrevision prevision)
    {
        ZoneId zona = ZoneId.of("America/Santiago");
        LocalDate atencion = LocalDate.of(2026, 3, 10);
        Clock reloj = Clock.fixed(LocalDate.of(2026, 1, 1).atStartOfDay(zona).toInstant(), zona);

        Paciente paciente = new Paciente(RUT, atencion.minusYears(40), prevision, TramoFonasa.B);
        SolicitudTarificacion solicitud = new SolicitudTarificacion(
                paciente, especialidad, atencion.atTime(10, 0));

        TarificadorService tarificador = new TarificadorService(
                (Reloj) () -> java.time.LocalDateTime.now(reloj),
                rut -> false);

        DetalleTarifa resultado = tarificador.calcular(solicitud);

        assertThat(resultado.copago()).isLessThanOrEqualTo(resultado.arancelBruto());
    }

    @Property
    @Label("PR-02: el copago nunca es negativo")
    void copagoNoNegativo(
            @ForAll("previsiones") TipoPrevision prevision,
            @ForAll("tramos") TramoFonasa tramo,
            @ForAll("booleanos") Boolean recargoUrgencia,
            @ForAll("horas") Integer hora,
            @ForAll("edades") Integer edad,
            @ForAll("booleanos") Boolean convenioEmpresa
    ) {
        ZoneId zona = ZoneId.of("America/Santiago");
        LocalDate hoy = LocalDate.of(2026, 1, 1);
        Clock reloj = Clock.fixed(hoy.atStartOfDay(zona).toInstant(), zona);

        LocalDate fechaAtencion = recargoUrgencia ? hoy : hoy.plusDays(10);

        Paciente paciente = new Paciente(RUT, fechaAtencion.minusYears(edad), prevision, tramo);
        SolicitudTarificacion solicitud = new SolicitudTarificacion(
                paciente, Especialidad.MEDICINA_GENERAL, fechaAtencion.atTime(hora, 0));

        TarificadorService tarificador = new TarificadorService(
                (Reloj) () -> java.time.LocalDateTime.now(reloj),
                rut -> convenioEmpresa);

        DetalleTarifa resultado = tarificador.calcular(solicitud);

        assertThat(resultado.copago()).isGreaterThanOrEqualTo(0L);
    }

    @Property
    @Label("PR-03: el arancel bruto es siempre la suma de arancel base + recargos")
    void arancelBrutoEsSuma(
            @ForAll("especialidades") Especialidad especialidad,
            @ForAll("booleanos") Boolean recargoUrgencia,
            @ForAll("horas") Integer hora
    ) {
        ZoneId zona = ZoneId.of("America/Santiago");
        LocalDate hoy = LocalDate.of(2026, 1, 1);
        Clock reloj = Clock.fixed(hoy.atStartOfDay(zona).toInstant(), zona);

        LocalDate fechaAtencion = recargoUrgencia ? hoy : hoy.plusDays(10);

        Paciente paciente = new Paciente(RUT, fechaAtencion.minusYears(40), TipoPrevision.PARTICULAR, null);
        SolicitudTarificacion solicitud = new SolicitudTarificacion(
                paciente, especialidad, fechaAtencion.atTime(hora, 0));

        TarificadorService tarificador = new TarificadorService(
                (Reloj) () -> java.time.LocalDateTime.now(reloj),
                rut -> false);

        DetalleTarifa resultado = tarificador.calcular(solicitud);

        assertThat(resultado.arancelBruto())
                .isEqualTo(resultado.arancelBase() + resultado.recargoUrgencia() + resultado.recargoHorarioExtendido());
    }

    @Property
    @Label("PR-04: la bonificación de Isapre nunca supera los $30.000 CLP")
    void bonificacionIsapreAcotada(
            @ForAll("especialidades") Especialidad especialidad,
            @ForAll("edades") Integer edad,
            @ForAll("booleanos") Boolean convenioEmpresa
    ) {
        ZoneId zona = ZoneId.of("America/Santiago");
        LocalDate atencion = LocalDate.of(2026, 1, 1);
        Clock reloj = Clock.fixed(atencion.atStartOfDay(zona).toInstant(), zona);

        Paciente paciente = new Paciente(RUT, atencion.minusYears(edad), TipoPrevision.ISAPRE, null);
        SolicitudTarificacion solicitud = new SolicitudTarificacion(
                paciente, especialidad, atencion.atTime(10, 0));

        TarificadorService tarificador = new TarificadorService(
                (Reloj) () -> java.time.LocalDateTime.now(reloj),
                rut -> convenioEmpresa);

        DetalleTarifa resultado = tarificador.calcular(solicitud);

        assertThat(resultado.bonificacion())
                .isLessThanOrEqualTo(30_000L);
    }

    @Property
    @Label("PR-05: calcular la misma solicitud dos veces produce el mismo resultado (idempotencia)")
    void calculoEsIdempotente(
            @ForAll("especialidades") Especialidad especialidad,
            @ForAll("previsiones") TipoPrevision prevision,
            @ForAll("tramos") TramoFonasa tramo,
            @ForAll("booleanos") Boolean recargoUrgencia,
            @ForAll("horas") Integer hora,
            @ForAll("edades") Integer edad,
            @ForAll("booleanos") Boolean convenioEmpresa
    ) {
        ZoneId zona = ZoneId.of("America/Santiago");
        LocalDate hoy = LocalDate.of(2026, 1, 1);
        Clock reloj = Clock.fixed(hoy.atStartOfDay(zona).toInstant(), zona);

        LocalDate fechaAtencion = recargoUrgencia ? hoy : hoy.plusDays(10);

        Paciente paciente = new Paciente(RUT, fechaAtencion.minusYears(edad), prevision, tramo);
        SolicitudTarificacion solicitud = new SolicitudTarificacion(
                paciente, especialidad, fechaAtencion.atTime(hora, 0));

        TarificadorService tarificador = new TarificadorService(
                (Reloj) () -> java.time.LocalDateTime.now(reloj),
                rut -> convenioEmpresa);

        DetalleTarifa resultado1 = tarificador.calcular(solicitud);
        DetalleTarifa resultado2 = tarificador.calcular(solicitud);

        assertThat(resultado1).isEqualTo(resultado2);
    }
}
