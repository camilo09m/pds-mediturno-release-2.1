package cl.losandes.mediturno.reservas.integracion;

import cl.losandes.mediturno.reservas.infraestructura.clientes.ConfiguracionClientes;
import cl.losandes.mediturno.reservas.infraestructura.clientes.ValidadorPrevisionHttp;
import com.github.tomakehurst.wiremock.WireMockServer;
import eu.rekawek.toxiproxy.Proxy;
import eu.rekawek.toxiproxy.ToxiproxyClient;
import eu.rekawek.toxiproxy.model.ToxicDirection;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.springboot3.circuitbreaker.autoconfigure.CircuitBreakerAutoConfiguration;
import io.github.resilience4j.springboot3.retry.autoconfigure.RetryAutoConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.aop.AopAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.Testcontainers;
import org.testcontainers.containers.ToxiproxyContainer;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

/**
 * Base de las pruebas de falla de red con Toxiproxy (E3-19).
 *
 * <p>Toxiproxy se levanta como contenedor efímero (Testcontainers) y se coloca delante del
 * Validador de Previsión: ms-reservas habla con el proxy {@code validador} y el proxy habla
 * con un WireMock que corre en la máquina de la prueba. El WireMock se alcanza desde el
 * contenedor con {@code host.testcontainers.internal} ({@link Testcontainers#exposeHostPorts}).
 * Cada prueba agrega o quita toxics con los ayudantes de esta clase; el proxy queda limpio
 * antes y después de cada una.</p>
 *
 * <p>Levanta solo el cliente real del Validador con su configuración de producción
 * (timeouts de {@code ConfiguracionClientes}; reintento y circuit breaker de
 * {@code application.yml}). No necesita el ambiente de docker compose.</p>
 */
@SpringBootTest(
        classes = {ValidadorPrevisionHttp.class, ConfiguracionClientes.class},
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ImportAutoConfiguration({
        AopAutoConfiguration.class,
        CircuitBreakerAutoConfiguration.class,
        RetryAutoConfiguration.class})
// Un solo proxy y un solo WireMock compartidos: las pruebas se ejecutan en secuencia.
@Execution(ExecutionMode.SAME_THREAD)
public abstract class BaseToxiproxy {

    private static final Logger log = LoggerFactory.getLogger(BaseToxiproxy.class);

    /** Versión del servidor Toxiproxy; el cliente Java del pom es 2.1.7 (API 2.x). */
    static final String IMAGEN_TOXIPROXY = "ghcr.io/shopify/toxiproxy:2.5.0";

    static final String NOMBRE_PROXY = "validador";
    /** Puerto del proxy dentro del contenedor (primero del rango que expone Testcontainers). */
    static final int PUERTO_PROXY = 8666;

    static final String RUT = "11.111.111-1";
    static final String RUTA = "/prevision/" + RUT;
    static final String AFILIADO =
            "{\"rut\":\"11.111.111-1\",\"afiliado\":true,\"prevision\":\"FONASA\",\"tramo\":\"B\"}";

    /** Doble del Validador, en el host de la prueba. Toxiproxy es su único cliente. */
    static final WireMockServer VALIDADOR_REAL;
    static final ToxiproxyContainer TOXIPROXY;
    static final ToxiproxyClient CONTROL;
    static final Proxy PROXY;

    static {
        VALIDADOR_REAL = new WireMockServer(wireMockConfig().dynamicPort());
        VALIDADOR_REAL.start();
        // Debe ir antes de iniciar el contenedor: agrega host.testcontainers.internal.
        Testcontainers.exposeHostPorts(VALIDADOR_REAL.port());

        TOXIPROXY = new ToxiproxyContainer(DockerImageName.parse(IMAGEN_TOXIPROXY)
                .asCompatibleSubstituteFor("shopify/toxiproxy"));
        TOXIPROXY.start();

        CONTROL = new ToxiproxyClient(TOXIPROXY.getHost(), TOXIPROXY.getControlPort());
        try {
            PROXY = CONTROL.createProxy(NOMBRE_PROXY, "0.0.0.0:" + PUERTO_PROXY,
                    "host.testcontainers.internal:" + VALIDADOR_REAL.port());
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo crear el proxy " + NOMBRE_PROXY, e);
        }
        log.info("Toxiproxy {} en {}:{}; proxy {} -> host.testcontainers.internal:{}",
                IMAGEN_TOXIPROXY, TOXIPROXY.getHost(), TOXIPROXY.getControlPort(),
                NOMBRE_PROXY, VALIDADOR_REAL.port());
    }

    @DynamicPropertySource
    static void apuntarAlProxy(DynamicPropertyRegistry registro) {
        registro.add("mediturno.clientes.validador-prevision.url", () ->
                "http://" + TOXIPROXY.getHost() + ":" + TOXIPROXY.getMappedPort(PUERTO_PROXY));
    }

    @Autowired
    protected CircuitBreakerRegistry circuitos;

    @BeforeEach
    void proxyLimpio() throws IOException {
        quitarToxics();
        PROXY.enable();
        VALIDADOR_REAL.resetAll();
        // Cada prueba parte con el circuito cerrado y contadores en cero.
        circuitos.circuitBreaker("validadorPrevision").reset();
    }

    @AfterEach
    void dejarProxyLimpio() throws IOException {
        quitarToxics();
        PROXY.enable();
    }

    // ------------------------------------------------------------------ ayudantes de toxics

    /** Latencia en la respuesta (del servicio hacia ms-reservas), en milisegundos. */
    protected static void agregarLatencia(String nombre, long ms) throws IOException {
        PROXY.toxics().latency(nombre, ToxicDirection.DOWNSTREAM, ms);
        registrarToxics("toxic agregado: latencia " + ms + " ms");
    }

    /** Corte de conexión: el proxy responde con RST apenas se establece. */
    protected static void agregarCorteReset(String nombre) throws IOException {
        PROXY.toxics().resetPeer(nombre, ToxicDirection.DOWNSTREAM, 0);
        registrarToxics("toxic agregado: reset_peer");
    }

    /**
     * Pérdida total de datos: el toxic {@code timeout} con valor 0 descarta lo que viaja en la
     * respuesta y mantiene la conexión abierta, sin cerrarla.
     */
    protected static void agregarPerdidaTotal(String nombre) throws IOException {
        PROXY.toxics().timeout(nombre, ToxicDirection.DOWNSTREAM, 0);
        registrarToxics("toxic agregado: timeout 0 (descarta datos, conexión abierta)");
    }

    /** Pérdida parcial: la conexión se cierra tras {@code bytes} bytes de respuesta. */
    protected static void agregarPerdidaParcial(String nombre, long bytes) throws IOException {
        PROXY.toxics().limitData(nombre, ToxicDirection.DOWNSTREAM, bytes);
        registrarToxics("toxic agregado: limit_data " + bytes + " bytes");
    }

    /** Fragmentación sin pérdida: trozos de {@code bytes} bytes con {@code retardoMicros} entre ellos. */
    protected static void agregarFragmentacion(String nombre, long bytes, long retardoMicros) throws IOException {
        PROXY.toxics().slicer(nombre, ToxicDirection.DOWNSTREAM, bytes, retardoMicros);
        registrarToxics("toxic agregado: slicer " + bytes + " bytes, " + retardoMicros + " us");
    }

    protected static void quitarToxic(String nombre) throws IOException {
        PROXY.toxics().get(nombre).remove();
        registrarToxics("toxic quitado: " + nombre);
    }

    private static void quitarToxics() throws IOException {
        for (var toxic : PROXY.toxics().getAll()) {
            toxic.remove();
        }
    }

    // ------------------------------------------------------------------------ bitácora

    /** Escribe en el log la configuración del proxy y sus toxics tal como los informa Toxiproxy. */
    protected static void registrarToxics(String contexto) {
        log.info("{} | proxy: {} | toxics: {}", contexto,
                obtener("/proxies/" + NOMBRE_PROXY), obtener("/proxies/" + NOMBRE_PROXY + "/toxics"));
    }

    private static String obtener(String ruta) {
        try {
            HttpRequest peticion = HttpRequest.newBuilder(URI.create(
                    "http://" + TOXIPROXY.getHost() + ":" + TOXIPROXY.getControlPort() + ruta)).GET().build();
            return HttpClient.newHttpClient()
                    .send(peticion, HttpResponse.BodyHandlers.ofString()).body().replaceAll("\\s+", " ");
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return "(no disponible: " + e + ")";
        }
    }
}
