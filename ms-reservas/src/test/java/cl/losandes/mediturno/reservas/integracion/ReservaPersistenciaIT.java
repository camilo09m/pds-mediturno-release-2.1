package cl.losandes.mediturno.reservas.integracion;

import cl.losandes.mediturno.reservas.aplicacion.CrearReservaCmd;
import cl.losandes.mediturno.reservas.aplicacion.RepositorioReservas;
import cl.losandes.mediturno.reservas.aplicacion.ReservaService;
import cl.losandes.mediturno.reservas.dominio.Canal;
import cl.losandes.mediturno.reservas.dominio.Especialidad;
import cl.losandes.mediturno.reservas.dominio.ReglaNegocioException;
import cl.losandes.mediturno.reservas.dominio.Reserva;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Persistencia y transaccionalidad contra PostgreSQL real (E3-11).
 *
 * <p>Cada prueba opera a través del servicio de la aplicación y luego lee la tabla
 * {@code reserva} directamente con SQL: lo que se verifica es lo que quedó guardado en la
 * base, no lo que el servicio devolvió en memoria. Cada prueba usa su propio bloque horario
 * y sus propios RUT, para no depender de las demás ni del orden de ejecución.</p>
 */
class ReservaPersistenciaIT extends BaseIntegracion {

    @Autowired ReservaService servicio;
    @Autowired RepositorioReservas reservas;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transaccion;

    /** Un miércoles hábil dentro de la ventana de 60 días, a la hora indicada. */
    private static LocalDateTime bloque(int hora, int minuto) {
        return LocalDate.now().plusDays(7)
                .with(TemporalAdjusters.next(DayOfWeek.WEDNESDAY))
                .atTime(hora, minuto);
    }

    private Reserva crear(String rut, Especialidad esp, LocalDateTime cuando) {
        return servicio.crear(new CrearReservaCmd(rut, esp, cuando, Canal.WEB, false));
    }

    private Map<String, Object> fila(Long id) {
        return jdbc.queryForMap("SELECT * FROM reserva WHERE id = ?", id);
    }

    private int enBloque(LocalDateTime cuando, Especialidad esp) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM reserva WHERE fecha_hora_atencion = ? AND especialidad = ?",
                Integer.class, cuando, esp.name());
    }

    @Test
    @DisplayName("crear una reserva la deja guardada en PostgreSQL con todos sus datos")
    void crearPersiste() {
        LocalDateTime cuando = bloque(9, 0);

        Reserva r = crear("10.000.001-1", Especialidad.MEDICINA_GENERAL, cuando);

        Map<String, Object> f = fila(r.id());
        assertThat(f.get("rut_paciente")).isEqualTo("10.000.001-1");
        assertThat(f.get("especialidad")).isEqualTo("MEDICINA_GENERAL");
        assertThat(f.get("estado")).isEqualTo(r.estado().name());
        assertThat(f.get("arancel_bruto")).isEqualTo(TARIFA.arancelBruto());
        assertThat(f.get("copago")).isEqualTo(TARIFA.copago());
    }

    @Test
    @DisplayName("una transición de estado (anular) queda persistida con su multa")
    void anularPersiste() {
        LocalDateTime cuando = bloque(10, 0);
        Reserva r = crear("10.000.002-2", Especialidad.NUTRICION, cuando);
        servicio.confirmar(r.id());

        Reserva anulada = servicio.anular(r.id());

        Map<String, Object> f = fila(r.id());
        assertThat(f.get("estado")).isEqualTo("ANULADA");
        assertThat(f.get("multa")).isEqualTo(anulada.multa());
    }

    @Test
    @DisplayName("Release 2.1: el tercer intento en un bloque de 2 cupos se rechaza y no deja fila")
    void bloqueLlenoNoDejaFila() {
        LocalDateTime cuando = bloque(11, 0);
        crear("10.000.003-3", Especialidad.PEDIATRIA, cuando);
        crear("10.000.004-4", Especialidad.PEDIATRIA, cuando);

        assertThatThrownBy(() -> crear("10.000.005-5", Especialidad.PEDIATRIA, cuando))
                .isInstanceOf(ReglaNegocioException.class)
                .hasMessageContaining("cupo");

        assertThat(enBloque(cuando, Especialidad.PEDIATRIA)).isEqualTo(2);
    }

    @Test
    @DisplayName("si la transacción falla después de guardar, PostgreSQL la revierte completa")
    void rollback() {
        LocalDateTime cuando = bloque(12, 0);

        assertThatThrownBy(() -> transaccion.executeWithoutResult(estado -> {
            crear("10.000.006-6", Especialidad.MEDICINA_GENERAL, cuando);
            assertThat(enBloque(cuando, Especialidad.MEDICINA_GENERAL))
                    .as("dentro de la transacción la fila existe").isEqualTo(1);
            throw new IllegalStateException("falla simulada después de guardar");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(enBloque(cuando, Especialidad.MEDICINA_GENERAL))
                .as("después del rollback no queda nada").isZero();
    }
}
