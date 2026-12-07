package cl.losandes.mediturno.reservas.integracion;

import cl.losandes.mediturno.reservas.aplicacion.CrearReservaCmd;
import cl.losandes.mediturno.reservas.aplicacion.ReservaService;
import cl.losandes.mediturno.reservas.aplicacion.eventos.Topics;
import cl.losandes.mediturno.reservas.dominio.Canal;
import cl.losandes.mediturno.reservas.dominio.Especialidad;
import cl.losandes.mediturno.reservas.dominio.Reserva;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Crea reservas para las pruebas de Kafka, cada una con su propio RUT y su propio bloque
 * horario futuro, para que ninguna prueba dependa de otra ni del orden de ejecución.
 *
 * <p>Los bloques son martes dentro de la ventana de 60 días (RN-RES-02), en las cinco
 * especialidades y los 30 bloques de 20 minutos de 08:00 a 18:00. Cada reserva toma el
 * siguiente bloque libre de la secuencia, así que nunca comparte bloque con otra: no
 * activa sobrecupo ni lista de espera. Las otras clases de integración usan miércoles y
 * jueves.</p>
 */
final class ReservasDePrueba {

    private static final AtomicInteger SECUENCIA = new AtomicInteger();
    private static final int ESPECIALIDADES = Especialidad.values().length;
    private static final int BLOQUES_POR_DIA = 30;

    private ReservasDePrueba() {
    }

    /**
     * Cuenta los eventos CONFIRMADA de la reserva que hay en {@code mediturno.reservas.eventos}
     * una vez que el flujo terminó.
     *
     * <p>El evento se publica de forma asíncrona, así que leer el topic justo después de
     * procesar podría no ver un evento duplicado que aún viaja. Para descartarlo se anula la
     * reserva y se espera su evento ANULADA: tiene la misma clave, va a la misma partición y
     * el productor es idempotente, de modo que cualquier CONFIRMADA publicada antes queda
     * antes que ANULADA. Se llama al final de la prueba, tras verificar el estado.</p>
     */
    static long contarConfirmadasEmitidas(ReservaService servicio, Long idReserva) {
        servicio.anular(idReserva);
        KafkaPrueba.esperar(Topics.RESERVAS_EVENTOS, KafkaPrueba.eventoDe(idReserva, "ANULADA"),
                1, Duration.ofSeconds(30));
        return KafkaPrueba.leer(Topics.RESERVAS_EVENTOS,
                KafkaPrueba.eventoDe(idReserva, "CONFIRMADA")).size();
    }

    /** Crea una reserva (queda en BORRADOR) en un bloque y con un RUT que nadie más usa. */
    static Reserva crear(ReservaService servicio) {
        int n = SECUENCIA.getAndIncrement();
        Especialidad esp = Especialidad.values()[n % ESPECIALIDADES];
        int bloque = (n / ESPECIALIDADES) % BLOQUES_POR_DIA;
        int semana = (n / ESPECIALIDADES) / BLOQUES_POR_DIA;
        LocalDateTime cuando = LocalDate.now().plusDays(14)
                .with(TemporalAdjusters.next(DayOfWeek.TUESDAY)).plusWeeks(semana)
                .atTime(8 + bloque / 3, (bloque % 3) * 20);
        String rut = "5%d.%03d.%03d-%d".formatted(n / 1_000_000 % 10, n / 1_000 % 1_000, n % 1_000, n % 10);
        return servicio.crear(new CrearReservaCmd(rut, esp, cuando, Canal.WEB, false));
    }
}
