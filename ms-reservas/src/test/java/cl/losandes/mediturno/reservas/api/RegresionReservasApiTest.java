package cl.losandes.mediturno.reservas.api;

import io.restassured.response.Response;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static cl.losandes.mediturno.reservas.api.ClienteReservas.*;
import static org.assertj.core.api.Assertions.assertThat;

/** Reloj propio y bloques disjuntos en una JVM efímera, sin vencimiento en segundo plano. */
class RegresionReservasApiTest extends BaseApiTest {
    private static final LocalDateTime INICIO = LocalDateTime.of(2028, 10, 2, 9, 0);
    private static final String ESPECIALIDAD = "MEDICINA_GENERAL";

    private record Fila(long primera, long segunda, long espera) {}

    private String paciente() {
        return crearPaciente(PerfilPaciente.particular());
    }

    private long reservar(String rut, LocalDateTime bloque, boolean espera, int minuto) {
        Response r = crearReserva(rut, ESPECIALIDAD, bloque, "WEB", espera, INICIO.plusMinutes(minuto));
        assertThat(r.statusCode()).as("crear: %s", r.asString()).isEqualTo(201);
        assertThat(r.jsonPath().getString("estado")).isEqualTo(espera ? "EN_ESPERA" : "BORRADOR");
        return r.jsonPath().getLong("id");
    }

    private Fila llenar(LocalDateTime bloque) {
        return new Fila(reservar(paciente(), bloque, false, 0),
                reservar(paciente(), bloque, false, 0), reservar(paciente(), bloque, true, 1));
    }

    private void estado(Response r, String esperado) {
        assertThat(r.statusCode()).as("respuesta: %s", r.asString()).isEqualTo(200);
        assertThat(r.jsonPath().getString("estado")).isEqualTo(esperado);
    }

    private void liberar(long id, int minuto) {
        estado(anular(id, INICIO.plusMinutes(minuto)), "ANULADA");
    }

    private void aceptar(long id, int minuto) {
        LocalDateTime ahora = INICIO.plusMinutes(minuto);
        estado(confirmar(id, ahora), "CONFIRMADA");
        estado(obtener(id, ahora), "CONFIRMADA");
    }

    @Test
    @DisplayName("CP-50: tres anuladas no consumen el límite de activas")
    void cp50_terminalesNoCuentan() {
        String rut = paciente();
        for (int dia = 1; dia <= 3; dia++) {
            liberar(reservar(rut, INICIO.plusDays(dia), false, 0), 0);
        }
        long nueva = reservar(rut, INICIO.plusDays(4), false, 0);
        estado(obtener(nueva, INICIO), "BORRADOR");
    }

    @Test
    @DisplayName("CP-51: a igualdad de ofertas recibe el cupo la espera más antigua")
    void cp51_desempatePorAntiguedad() {
        LocalDateTime bloque = INICIO.plusDays(8);
        Fila fila = llenar(bloque);
        long reciente = reservar(paciente(), bloque, true, 2);
        liberar(fila.primera(), 3);
        aceptar(fila.espera(), 4);
        assertError(confirmar(reciente, INICIO.plusMinutes(5)), 409, "RES-11-SIN-OFERTA");
    }

    @Test
    @DisplayName("CP-52: la oferta admite confirmación exactamente a los 15 minutos")
    void cp52_minutoQuinceInclusivo() {
        Fila fila = llenar(INICIO.plusDays(9));
        liberar(fila.primera(), 3);
        aceptar(fila.espera(), 18);
    }

    @Test
    @DisplayName("CP-53: el listado global ordena por cita, no por inserción")
    void cp53_ordenCronologicoGlobal() {
        long tarde = reservar(paciente(), INICIO.plusDays(11), false, 0);
        long temprano = reservar(paciente(), INICIO.plusDays(10), false, 0);
        Response r = spec(INICIO).get("/api/reservas");
        assertThat(r.statusCode()).isEqualTo(200);
        List<Long> ids = r.jsonPath().getList("id", Long.class);
        assertThat(ids).containsSubsequence(temprano, tarde);
    }

    @Test
    @DisplayName("CP-54: menos ofertas prevalece sobre mayor antigüedad")
    void cp54_prioridadPorOfertas() {
        LocalDateTime bloque = INICIO.plusDays(15);
        Fila fila = llenar(bloque);
        liberar(fila.primera(), 2);
        // La oferta ocupa el primer cupo hasta el minuto 17. La nueva espera tiene cero ofertas.
        long reciente = reservar(paciente(), bloque, true, 3);
        liberar(fila.segunda(), 18);
        aceptar(reciente, 19);
    }

    @Test
    @DisplayName("CP-55: al liberar un cupo se ofrece sin confirmar automáticamente")
    void cp55_confirmacionExplicita() {
        Fila fila = llenar(INICIO.plusDays(16));
        liberar(fila.primera(), 3);
        LocalDateTime ahora = INICIO.plusMinutes(3);
        estado(obtener(fila.primera(), ahora), "ANULADA");
        estado(obtener(fila.espera(), ahora), "EN_ESPERA");
        aceptar(fila.espera(), 8);
    }
}
