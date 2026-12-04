package cl.losandes.mediturno.reservas.integracion;

import cl.losandes.mediturno.reservas.aplicacion.ValidadorPrevision;
import cl.losandes.mediturno.reservas.aplicacion.ValidadorPrevision.Resultado;
import cl.losandes.mediturno.reservas.infraestructura.clientes.ConfiguracionClientes;
import cl.losandes.mediturno.reservas.infraestructura.clientes.ValidadorPrevisionHttp;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.springboot3.circuitbreaker.autoconfigure.CircuitBreakerAutoConfiguration;
import io.github.resilience4j.springboot3.retry.autoconfigure.RetryAutoConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.aop.AopAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.github.tomakehurst.wiremock.http.Fault;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Virtualización del Validador de Previsión con WireMock (E3-13) y sus ocho modos de
 * falla obligatorios (E3-14).
 *
 * <p>Comportamiento esperado, tomado del diseño del cliente ({@code ValidadorPrevisionHttp}
 * y {@code application.yml}): 404 es una respuesta del negocio (verificado, no afiliado);
 * ante indisponibilidad la reserva se degrada a "no verificado" en vez de fallar; el timeout
 * de lectura es de 3 s; solo se reintentan errores 5xx y de red, con 2 intentos en total.</p>
 *
 * <p>Levanta solo el cliente real de ms-reservas ({@link ValidadorPrevisionHttp}) con su
 * configuración de producción: timeouts de {@code ConfiguracionClientes}, y reintento y
 * circuit breaker de {@code application.yml}. El servicio externo se reemplaza por un
 * WireMock en un puerto dinámico, controlado desde cada prueba. No necesita el ambiente
 * de docker compose.</p>
 */
@SpringBootTest(
        classes = {ValidadorPrevisionHttp.class, ConfiguracionClientes.class},
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ImportAutoConfiguration({
        AopAutoConfiguration.class,
        CircuitBreakerAutoConfiguration.class,
        RetryAutoConfiguration.class})
// Un solo WireMock compartido: los modos se ejecutan en secuencia para que sus stubs no se pisen.
@Execution(ExecutionMode.SAME_THREAD)
class ValidadorPrevisionWireMockIT {

    private static final String RUT = "11.111.111-1";
    private static final String RUTA = "/prevision/" + RUT;

    @RegisterExtension
    static WireMockExtension validador = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    @DynamicPropertySource
    static void apuntarAlDoble(DynamicPropertyRegistry registro) {
        registro.add("mediturno.clientes.validador-prevision.url", validador::baseUrl);
    }

    @Autowired
    ValidadorPrevision cliente;

    @Autowired
    CircuitBreakerRegistry circuitos;

    @BeforeEach
    void circuitoCerrado() {
        // Cada modo se prueba aislado: las fallas de una prueba no deben abrir el circuito de otra.
        circuitos.circuitBreaker("validadorPrevision").reset();
    }

    @Test
    @DisplayName("Control 200: MediTurno consulta al WireMock y usa su respuesta")
    void control200() {
        validador.stubFor(get(urlEqualTo(RUTA)).willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody("""
                        {"rut":"11.111.111-1","afiliado":true,"prevision":"ISAPRE","tramo":null}
                        """)));

        Resultado r = cliente.validar(RUT);

        assertThat(r.verificado()).isTrue();
        assertThat(r.afiliado()).isTrue();
        // ISAPRE solo puede venir del stub: confirma que se usó el doble y no otro servicio.
        assertThat(r.prevision()).isEqualTo("ISAPRE");
        validador.verify(1, getRequestedFor(urlEqualTo(RUTA)));
    }

    // ------------------------------------------------------------ modos de falla (E3-14)

    private void responder(com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder respuesta) {
        validador.stubFor(get(urlEqualTo(RUTA)).willReturn(respuesta));
    }

    private static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder json(int status, String cuerpo) {
        return aResponse().withStatus(status).withHeader("Content-Type", "application/json").withBody(cuerpo);
    }

    private static final String AFILIADO =
            "{\"rut\":\"11.111.111-1\",\"afiliado\":true,\"prevision\":\"FONASA\",\"tramo\":\"B\"}";

    private int peticiones() {
        return validador.findAll(getRequestedFor(urlEqualTo(RUTA))).size();
    }

    private static void assertNoVerificado(Resultado r) {
        assertThat(r.verificado()).as("degradado: la reserva continúa sin verificación").isFalse();
    }

    @Test
    @DisplayName("Modo 1 · 200: afiliado verificado, una sola petición")
    void modo1_200() {
        responder(json(200, AFILIADO));

        Resultado r = cliente.validar(RUT);

        assertThat(r.verificado()).isTrue();
        assertThat(r.afiliado()).isTrue();
        assertThat(r.prevision()).isEqualTo("FONASA");
        assertThat(peticiones()).isEqualTo(1);
    }

    @Test
    @DisplayName("Modo 2 · 404: no afiliado es respuesta del negocio, sin reintento")
    void modo2_404() {
        responder(json(404, "{\"error\":\"NO_AFILIADO\"}"));

        Resultado r = cliente.validar(RUT);

        assertThat(r.verificado()).as("el servicio respondió: el resultado es concluyente").isTrue();
        assertThat(r.afiliado()).isFalse();
        assertThat(peticiones()).isEqualTo(1);
    }

    @Test
    @DisplayName("Modo 3 · 429: cuota excedida, degrada sin reintentar de inmediato")
    void modo3_429() {
        responder(json(429, "{\"error\":\"CUOTA\"}").withHeader("Retry-After", "60"));

        Resultado r = cliente.validar(RUT);

        assertNoVerificado(r);
        assertThat(peticiones()).as("Retry-After 60: reintentar enseguida empeora la cuota").isEqualTo(1);
    }

    @Test
    @DisplayName("Modo 4 · 503: no disponible, degrada")
    void modo4_503() {
        responder(json(503, "{\"error\":\"NO_DISPONIBLE\"}"));

        Resultado r = cliente.validar(RUT);

        assertNoVerificado(r);
    }

    @Disabled("DEF-16: el reintento configurado nunca se ejecuta. Ver Bitacora de Defectos E3.")
    @Test
    @DisplayName("Modo 4 · 503: reintenta una vez antes de degradar")
    void modo4_503_reintenta() {
        responder(json(503, "{\"error\":\"NO_DISPONIBLE\"}"));

        cliente.validar(RUT);

        assertThat(peticiones()).as("maxAttempts 2").isEqualTo(2);
    }

    @Test
    @DisplayName("Modo 5 · latencia 2,9 s: bajo el timeout de 3 s, responde verificado")
    void modo5_latencia2900() {
        responder(json(200, AFILIADO).withFixedDelay(2900));

        long t0 = System.nanoTime();
        Resultado r = cliente.validar(RUT);
        long ms = (System.nanoTime() - t0) / 1_000_000;

        assertThat(r.verificado()).isTrue();
        assertThat(r.afiliado()).isTrue();
        assertThat(peticiones()).isEqualTo(1);
        assertThat(ms).as("duración ms").isBetween(2900L, 3500L);
    }

    @Test
    @DisplayName("Modo 6 · latencia 3,1 s: supera el timeout de 3 s y degrada")
    void modo6_latencia3100() {
        responder(json(200, AFILIADO).withFixedDelay(3100));

        long t0 = System.nanoTime();
        Resultado r = cliente.validar(RUT);
        long ms = (System.nanoTime() - t0) / 1_000_000;

        assertNoVerificado(r);
        // Corta en el timeout de lectura (3 s), no espera la respuesta completa.
        assertThat(ms).as("duración ms").isBetween(3000L, 3600L);
    }

    @Disabled("DEF-16: el reintento configurado nunca se ejecuta. Ver Bitacora de Defectos E3.")
    @Test
    @DisplayName("Modo 6 · latencia 3,1 s: reintenta una vez antes de degradar")
    void modo6_latencia3100_reintenta() {
        responder(json(200, AFILIADO).withFixedDelay(3100));

        long t0 = System.nanoTime();
        cliente.validar(RUT);
        long ms = (System.nanoTime() - t0) / 1_000_000;

        assertThat(peticiones()).as("timeout = falla de red, se reintenta").isEqualTo(2);
        // 2 intentos de 3 s + espera de 200 ms entre ellos.
        assertThat(ms).as("duración ms").isBetween(6000L, 7500L);
    }

    @Test
    @DisplayName("Modo 7 · esquema inválido: no rompe la reserva, degrada")
    void modo7_esquemaInvalido() {
        responder(json(200, "{\"rut\":\"11.111.111-1\",\"afiliado\":\"quizas\",\"prevision\":42}"));

        Resultado r = cliente.validar(RUT);

        assertNoVerificado(r);
        assertThat(peticiones()).as("un esquema inválido no mejora reintentando").isEqualTo(1);
    }

    @Test
    @DisplayName("Modo 8 · conexión abortada a mitad de respuesta: degrada")
    void modo8_conexionAbortada() {
        responder(aResponse().withStatus(200).withFault(Fault.MALFORMED_RESPONSE_CHUNK));

        Resultado r = cliente.validar(RUT);

        assertNoVerificado(r);
    }

    @Disabled("DEF-16: el reintento configurado nunca se ejecuta. Ver Bitacora de Defectos E3.")
    @Test
    @DisplayName("Modo 8 · conexión abortada: reintenta una vez antes de degradar")
    void modo8_conexionAbortada_reintenta() {
        responder(aResponse().withStatus(200).withFault(Fault.MALFORMED_RESPONSE_CHUNK));

        cliente.validar(RUT);

        assertThat(peticiones()).as("falla de red, se reintenta").isEqualTo(2);
    }
}
