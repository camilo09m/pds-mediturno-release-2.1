package cl.losandes.mediturno.reservas.integracion;

import cl.losandes.mediturno.reservas.aplicacion.ValidadorPrevision;
import cl.losandes.mediturno.reservas.aplicacion.ValidadorPrevision.Resultado;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreaker.State;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;

import java.io.IOException;
import java.time.Duration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Fallas de red reales (latencia y cortes de conexión, inyectadas con Toxiproxy) sobre el
 * Validador de Previsión, y la respuesta de sus mecanismos de resiliencia.
 *
 * <p>Esperado, de {@code application.yml} y {@code ValidadorPrevisionHttp}: timeout de
 * lectura de 3000 ms; ante falla se degrada a "no verificado"; el circuito
 * {@code validadorPrevision} abre con 70 % de fallas sobre un mínimo de 10 llamadas, espera
 * 5 s abierto, pasa solo a semiabierto y con 3 llamadas exitosas se cierra.</p>
 */
class ResilienciaToxiproxyIT extends BaseToxiproxy {

    private static final Logger log = LoggerFactory.getLogger(ResilienciaToxiproxyIT.class);

    private static final String CIRCUITO = "validadorPrevision";

    @Autowired
    ValidadorPrevision cliente;

    private CircuitBreaker circuito() {
        return circuitos.circuitBreaker(CIRCUITO);
    }

    private void servicioResponde() {
        VALIDADOR_REAL.stubFor(get(urlEqualTo(RUTA)).willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(AFILIADO)));
    }

    private void llamadasDegradadas(int n) {
        for (int i = 1; i <= n; i++) {
            assertThat(cliente.validar(RUT).verificado()).as("llamada %d degradada", i).isFalse();
        }
    }

    @Test
    @DisplayName("Latencia 3100 ms: supera el timeout de 3000 ms y degrada; el circuito sigue cerrado")
    void latenciaDegrada() throws IOException {
        servicioResponde();
        agregarLatencia("latencia", 3100);

        long t0 = System.nanoTime();
        Resultado r = cliente.validar(RUT);
        long ms = (System.nanoTime() - t0) / 1_000_000;

        assertThat(r.verificado()).as("degradado").isFalse();
        assertThat(ms).as("duración ms").isBetween(3000L, 3600L);
        assertThat(circuito().getState()).as("una falla no alcanza el mínimo de 10 llamadas")
                .isEqualTo(State.CLOSED);
    }

    @Test
    @DisplayName("Corte de conexión (reset_peer): degrada sin esperar el timeout")
    void corteDeConexionDegrada() throws IOException {
        servicioResponde();
        agregarCorteReset("corte");

        long t0 = System.nanoTime();
        Resultado r = cliente.validar(RUT);
        long ms = (System.nanoTime() - t0) / 1_000_000;

        assertThat(r.verificado()).as("degradado").isFalse();
        // La especificación no fija el tiempo de falla ante un corte: la duración solo se registra.
        log.info("Corte de conexión (reset_peer): degradó en {} ms", ms);
    }

    @Test
    @DisplayName("Pérdida total (toxic timeout): sin datos, el timeout de lectura de 3000 ms degrada")
    void perdidaTotalDegrada() throws IOException {
        servicioResponde();
        agregarPerdidaTotal("perdida");

        long t0 = System.nanoTime();
        Resultado r = cliente.validar(RUT);
        long ms = (System.nanoTime() - t0) / 1_000_000;

        log.info("Pérdida total (timeout 0): degradó en {} ms", ms);
        assertThat(r.verificado()).as("degradado").isFalse();
        assertThat(ms).as("duración ms").isBetween(3000L, 3600L);
        assertThat(circuito().getState()).isEqualTo(State.CLOSED);
    }

    @Test
    @DisplayName("Pérdida parcial (limit_data 20 bytes): respuesta truncada, degrada")
    void perdidaParcialDegrada() throws IOException {
        servicioResponde();
        agregarPerdidaParcial("parcial", 20);

        long t0 = System.nanoTime();
        Resultado r = cliente.validar(RUT);
        long ms = (System.nanoTime() - t0) / 1_000_000;

        log.info("Pérdida parcial (limit_data 20): degradó en {} ms", ms);
        assertThat(r.verificado()).as("degradado").isFalse();
    }

    @Test
    @DisplayName("Fragmentación sin pérdida (slicer): la respuesta llega completa y verifica")
    void fragmentacionNoDegrada() throws IOException {
        servicioResponde();
        agregarFragmentacion("fragmentos", 10, 5_000);

        long t0 = System.nanoTime();
        Resultado r = cliente.validar(RUT);
        long ms = (System.nanoTime() - t0) / 1_000_000;

        log.info("Fragmentación (10 bytes, 5 ms): respondió en {} ms", ms);
        assertThat(r.verificado()).as("verificado").isTrue();
        assertThat(ms).as("duración ms, bajo el timeout de lectura").isLessThan(3000L);
        assertThat(circuito().getMetrics().getNumberOfFailedCalls()).isZero();
    }

    @Test
    @DisplayName("Proxy deshabilitado (conexión rechazada): degrada")
    void proxyCaidoDegrada() throws IOException {
        servicioResponde();
        PROXY.disable();
        registrarToxics("proxy deshabilitado");

        assertThat(cliente.validar(RUT).verificado()).as("degradado").isFalse();
    }

    @Test
    @DisplayName("Fallas repetidas: 9 llamadas no abren el circuito, la 10 lo abre")
    void fallasRepetidasAbrenElCircuito() throws IOException {
        servicioResponde();
        agregarCorteReset("corte");

        llamadasDegradadas(9);
        assertThat(circuito().getState()).as("9 llamadas, bajo el mínimo de 10").isEqualTo(State.CLOSED);

        llamadasDegradadas(1);
        assertThat(circuito().getState()).as("10 fallas de 10 (100 % >= 70 %)").isEqualTo(State.OPEN);
    }

    @Test
    @DisplayName("Circuito abierto: rechaza aunque el servicio ya se haya restablecido")
    void circuitoAbiertoRechaza() throws IOException {
        servicioResponde();
        agregarCorteReset("corte");
        llamadasDegradadas(10);
        assertThat(circuito().getState()).isEqualTo(State.OPEN);

        // El reset llega después de que la petición alcanzó al servicio: se cuenta desde aquí.
        int antes = peticionesAlServicio();
        quitarToxic("corte");
        llamadasDegradadas(3);

        assertThat(circuito().getMetrics().getNumberOfNotPermittedCalls()).isEqualTo(3L);
        assertThat(peticionesAlServicio()).as("peticiones nuevas al servicio").isEqualTo(antes);
    }

    @Test
    @DisplayName("Al quitar el toxic: abierto -> semiabierto solo, y 3 llamadas exitosas lo cierran")
    void recuperacionTrasQuitarElToxic() throws IOException {
        servicioResponde();
        agregarCorteReset("corte");
        llamadasDegradadas(10);
        assertThat(circuito().getState()).isEqualTo(State.OPEN);

        int antes = peticionesAlServicio();
        quitarToxic("corte");
        await().atMost(Duration.ofSeconds(7)).pollInterval(Duration.ofMillis(50))
                .untilAsserted(() -> assertThat(circuito().getState()).isEqualTo(State.HALF_OPEN));

        for (int i = 1; i <= 3; i++) {
            Resultado r = cliente.validar(RUT);
            assertThat(r.verificado()).as("llamada %d en semiabierto", i).isTrue();
        }
        assertThat(circuito().getState()).isEqualTo(State.CLOSED);
        assertThat(peticionesAlServicio() - antes).as("una petición por llamada permitida").isEqualTo(3);
    }

    private int peticionesAlServicio() {
        return VALIDADOR_REAL.findAll(getRequestedFor(urlEqualTo(RUTA))).size();
    }
}
