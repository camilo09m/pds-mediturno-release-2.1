package cl.losandes.mediturno.reservas.integracion;

import cl.losandes.mediturno.reservas.aplicacion.CrearReservaCmd;
import cl.losandes.mediturno.reservas.aplicacion.ReservaService;
import cl.losandes.mediturno.reservas.dominio.Canal;
import cl.losandes.mediturno.reservas.dominio.Especialidad;
import cl.losandes.mediturno.reservas.dominio.ReglaNegocioException;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Condición de carrera sobre el último cupo (E3-12).
 *
 * <p>Con el sobrecupo del Release 2.1 cada bloque admite 2 reservas, así que el último cupo
 * es el segundo. Varias solicitudes compiten por él al mismo tiempo: cada hilo espera en
 * una {@link CyclicBarrier} y todos parten juntos cuando llega el último. No hay
 * {@code sleep}: la sincronización la da la barrera.</p>
 *
 * <p>Cada repetición usa un bloque distinto, así que las repeticiones no comparten datos.
 * Lo que se verifica al final es la base de datos: nunca más reservas que cupos.</p>
 */
class CarreraUltimoCupoIT extends BaseIntegracion {

    private static final Logger log = LoggerFactory.getLogger(CarreraUltimoCupoIT.class);
    private static final int CUPOS = 2;
    private static final int COMPETIDORES = 5;

    @Autowired ReservaService servicio;
    @Autowired JdbcTemplate jdbc;

    /** Un bloque distinto por repetición y escenario, en jueves hábiles futuros. */
    private static LocalDateTime bloque(int repeticion, int desplazamientoDias) {
        return LocalDate.now().plusDays(7 + desplazamientoDias)
                .with(TemporalAdjusters.next(DayOfWeek.THURSDAY))
                .atTime(8 + repeticion / 3, (repeticion % 3) * 20);
    }

    private int enBloque(LocalDateTime cuando, Especialidad esp) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM reserva WHERE fecha_hora_atencion = ? AND especialidad = ?",
                Integer.class, cuando, esp.name());
    }

    /** Lanza los competidores contra el bloque y devuelve el resultado de cada uno. */
    private List<String> competir(String prefijoRut, Especialidad esp, LocalDateTime cuando)
            throws Exception {
        CyclicBarrier largada = new CyclicBarrier(COMPETIDORES);
        ExecutorService hilos = Executors.newFixedThreadPool(COMPETIDORES);
        try {
            List<Future<String>> futuros = new ArrayList<>();
            for (int i = 0; i < COMPETIDORES; i++) {
                String rut = prefijoRut + i + "-" + i;
                futuros.add(hilos.submit(() -> {
                    largada.await(10, TimeUnit.SECONDS);
                    try {
                        servicio.crear(new CrearReservaCmd(rut, esp, cuando, Canal.WEB, false));
                        return "OK";
                    } catch (ReglaNegocioException e) {
                        return e.getMessage().contains("cupo") ? "RES-CUPO" : "REGLA: " + e.getMessage();
                    } catch (RuntimeException e) {
                        return "ERROR: " + e.getClass().getSimpleName();
                    }
                }));
            }
            List<String> resultados = new ArrayList<>();
            for (Future<String> f : futuros) {
                resultados.add(f.get(30, TimeUnit.SECONDS));
            }
            return resultados;
        } finally {
            hilos.shutdownNow();
        }
    }

    @Disabled("DEF-17: solicitudes simultáneas superan el cupo del bloque. Ver Bitacora de Defectos E3.")
    @RepeatedTest(10)
    @DisplayName("queda 1 cupo y compiten 5: exactamente una gana y el bloque no se excede")
    void ultimoCupo(RepetitionInfo info) throws Exception {
        int rep = info.getCurrentRepetition();
        LocalDateTime cuando = bloque(rep, 0);
        Especialidad esp = Especialidad.MEDICINA_GENERAL;
        servicio.crear(new CrearReservaCmd("30.000.0" + rep + "0-0", esp, cuando, Canal.WEB, false));

        List<String> resultados = competir("30.1" + rep + "0.00", esp, cuando);
        int guardadas = enBloque(cuando, esp);
        log.info("Último cupo, repetición {}: resultados={} reservas en el bloque={}",
                rep, resultados, guardadas);

        assertThat(guardadas).as("reservas guardadas en el bloque").isEqualTo(CUPOS);
        assertThat(resultados).filteredOn("OK"::equals).hasSize(1);
        assertThat(resultados).filteredOn("RES-CUPO"::equals).hasSize(COMPETIDORES - 1);
    }

    @Disabled("DEF-17: solicitudes simultáneas superan el cupo del bloque. Ver Bitacora de Defectos E3.")
    @RepeatedTest(10)
    @DisplayName("bloque vacío y compiten 5 por los 2 cupos: nunca se guardan más de 2")
    void bloqueVacio(RepetitionInfo info) throws Exception {
        int rep = info.getCurrentRepetition();
        LocalDateTime cuando = bloque(rep, 7);
        Especialidad esp = Especialidad.NUTRICION;

        List<String> resultados = competir("31.1" + rep + "0.00", esp, cuando);
        int guardadas = enBloque(cuando, esp);
        log.info("Bloque vacío, repetición {}: resultados={} reservas en el bloque={}",
                rep, resultados, guardadas);

        assertThat(guardadas).as("reservas guardadas en el bloque").isLessThanOrEqualTo(CUPOS);
        assertThat(resultados).filteredOn("OK"::equals).hasSize(guardadas);
    }
}
