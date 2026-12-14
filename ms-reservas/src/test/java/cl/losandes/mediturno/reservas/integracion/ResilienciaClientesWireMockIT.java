package cl.losandes.mediturno.reservas.integracion;

import cl.losandes.mediturno.reservas.aplicacion.RepositorioPacientes;
import cl.losandes.mediturno.reservas.aplicacion.TarificadorPort;
import cl.losandes.mediturno.reservas.aplicacion.ValidadorPrevision;
import cl.losandes.mediturno.reservas.dominio.Especialidad;
import cl.losandes.mediturno.reservas.dominio.Paciente;
import cl.losandes.mediturno.reservas.dominio.TipoPrevision;
import cl.losandes.mediturno.reservas.infraestructura.clientes.ConfiguracionClientes;
import cl.losandes.mediturno.reservas.infraestructura.clientes.RepositorioPacientesHttp;
import cl.losandes.mediturno.reservas.infraestructura.clientes.ServicioNoDisponibleException;
import cl.losandes.mediturno.reservas.infraestructura.clientes.TarificadorHttp;
import cl.losandes.mediturno.reservas.infraestructura.clientes.ValidadorPrevisionHttp;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreaker.State;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.circuitbreaker.event.CircuitBreakerOnStateTransitionEvent;
import io.github.resilience4j.springboot3.circuitbreaker.autoconfigure.CircuitBreakerAutoConfiguration;
import io.github.resilience4j.springboot3.retry.autoconfigure.RetryAutoConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.aop.AopAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.request;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Circuit breaker, timeout, fallback y reintento de los tres clientes HTTP de ms-reservas
 * (Validador de Previsión, ms-tarificacion y ms-pacientes), con un WireMock por cliente.
 *
 * <p>Valores esperados, de {@code application.yml} y del código de los clientes:</p>
 * <ul>
 *   <li>Circuit breaker {@code compartida} (tarificacion, pacientes): ventana de 20 llamadas,
 *       mínimo 10, abre con tasa de falla de 50 %, 10 s abierto, 3 llamadas en semiabierto,
 *       transición automática a semiabierto. {@code validadorPrevision}: abre con 70 % y
 *       espera 5 s.</li>
 *   <li>Timeout de lectura: 2000 ms en tarificacion y pacientes (3000 ms en el Validador,
 *       ya cubierto por {@link ValidadorPrevisionWireMockIT}).</li>
 *   <li>Fallback: el Validador degrada a "no verificado"; tarificacion y pacientes lanzan
 *       {@link ServicioNoDisponibleException}, que {@code ManejadorDeErrores} responde con
 *       503 y los códigos {@code TAR-NO-DISPONIBLE} y {@code PAC-NO-DISPONIBLE}.</li>
 *   <li>Reintento: {@code maxAttempts} 3 con espera de 200 ms y factor 2, ante
 *       {@code ResourceAccessException} y {@code HttpServerErrorException}; un 404 no se
 *       reintenta ni cuenta para el circuito.</li>
 * </ul>
 *
 * <p>Las pruebas de umbral cuentan una llamada del cliente como un registro en el circuito.
 * Esa equivalencia se verifica en {@code unaLlamadaFallidaUnRegistro}: tras N llamadas con 503,
 * el circuito registra exactamente N llamadas fallidas y el servicio recibe exactamente N
 * peticiones.</p>
 *
 * <p>Umbral inclusivo: según la documentación de Resilience4j
 * (https://resilience4j.readme.io/docs/circuitbreaker), el circuito abre cuando la tasa de
 * fallas es igual o mayor al umbral; {@code application.yml} no lo fija.</p>
 */
@SpringBootTest(
        classes = {ValidadorPrevisionHttp.class, TarificadorHttp.class, RepositorioPacientesHttp.class,
                ConfiguracionClientes.class},
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ImportAutoConfiguration({
        AopAutoConfiguration.class,
        CircuitBreakerAutoConfiguration.class,
        RetryAutoConfiguration.class})
@Execution(ExecutionMode.SAME_THREAD)
class ResilienciaClientesWireMockIT {

    private static final Logger log = LoggerFactory.getLogger(ResilienciaClientesWireMockIT.class);

    private static final String RUT = "11.111.111-1";

    @RegisterExtension
    static WireMockExtension validadorMock = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort()).build();
    @RegisterExtension
    static WireMockExtension tarificacionMock = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort()).build();
    @RegisterExtension
    static WireMockExtension pacientesMock = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort()).build();

    @DynamicPropertySource
    static void apuntarALosDobles(DynamicPropertyRegistry registro) {
        registro.add("mediturno.clientes.validador-prevision.url", validadorMock::baseUrl);
        registro.add("mediturno.clientes.tarificacion.url", tarificacionMock::baseUrl);
        registro.add("mediturno.clientes.pacientes.url", pacientesMock::baseUrl);
    }

    /** Un cliente bajo prueba y su configuración esperada (de {@code application.yml}). */
    enum Cliente {
        VALIDADOR("validadorPrevision", "GET", "/prevision/" + RUT, 70, 5_000, 2) {
            WireMockExtension mock() { return validadorMock; }
            String cuerpoOk() {
                return "{\"rut\":\"11.111.111-1\",\"afiliado\":true,\"prevision\":\"FONASA\",\"tramo\":\"B\"}";
            }
        },
        TARIFICACION("tarificacion", "POST", "/api/tarificacion/calcular", 50, 10_000, 3) {
            WireMockExtension mock() { return tarificacionMock; }
            String cuerpoOk() {
                return "{\"arancelBase\":25000,\"recargoUrgencia\":0,\"recargoHorarioExtendido\":0,"
                        + "\"arancelBruto\":25000,\"bonificacion\":22500,\"descuentoAplicado\":null,"
                        + "\"montoDescuento\":0,\"copago\":2500}";
            }
        },
        PACIENTES("pacientes", "GET", "/api/pacientes/" + RUT, 50, 10_000, 3) {
            WireMockExtension mock() { return pacientesMock; }
            String cuerpoOk() {
                return "{\"rut\":\"11.111.111-1\",\"nombre\":\"Paciente de prueba\","
                        + "\"fechaNacimiento\":\"1990-01-01\",\"prevision\":\"PARTICULAR\","
                        + "\"tramoFonasa\":null,\"convenioEmpresa\":false}";
            }
        };

        final String circuito;
        final String metodo;
        final String ruta;
        final int umbralFallaPct;
        final long esperaAbiertoMs;
        final int maxIntentos;

        Cliente(String circuito, String metodo, String ruta, int umbralFallaPct,
                long esperaAbiertoMs, int maxIntentos) {
            this.circuito = circuito;
            this.metodo = metodo;
            this.ruta = ruta;
            this.umbralFallaPct = umbralFallaPct;
            this.esperaAbiertoMs = esperaAbiertoMs;
            this.maxIntentos = maxIntentos;
        }

        abstract WireMockExtension mock();

        abstract String cuerpoOk();

        void responder(ResponseDefinitionBuilder respuesta) {
            mock().stubFor(request(metodo, urlEqualTo(ruta)).willReturn(respuesta));
        }

        void responderOk() {
            responder(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                    .withBody(cuerpoOk()));
        }

        void responderEstado(int estado) {
            responder(aResponse().withStatus(estado).withHeader("Content-Type", "application/json")
                    .withBody("{}"));
        }

        int peticiones() {
            return mock().findAll(RequestPatternBuilder.allRequests()).size();
        }
    }

    @Autowired ValidadorPrevision validador;
    @Autowired TarificadorPort tarificador;
    @Autowired RepositorioPacientes pacientes;
    @Autowired CircuitBreakerRegistry circuitos;

    private final List<CircuitBreakerOnStateTransitionEvent> transiciones = new CopyOnWriteArrayList<>();

    @BeforeEach
    void circuitosCerrados() {
        transiciones.clear();
        for (Cliente c : Cliente.values()) {
            CircuitBreaker cb = circuitos.circuitBreaker(c.circuito);
            cb.reset();
            cb.getEventPublisher().onStateTransition(transiciones::add);
        }
    }

    private CircuitBreaker circuito(Cliente c) {
        return circuitos.circuitBreaker(c.circuito);
    }

    /**
     * Hace una llamada al cliente y dice si se degradó: el Validador devuelve "no verificado";
     * tarificacion y pacientes lanzan {@link ServicioNoDisponibleException} con su servicio.
     */
    private boolean llamarYDegradado(Cliente c) {
        switch (c) {
            case VALIDADOR:
                return !validador.validar(RUT).verificado();
            case TARIFICACION:
                try {
                    tarificador.tarificar(paciente(), Especialidad.values()[0],
                            LocalDateTime.of(2026, 12, 14, 10, 0), LocalDateTime.of(2026, 12, 7, 9, 0));
                    return false;
                } catch (ServicioNoDisponibleException e) {
                    assertThat(e.servicio()).isEqualTo("ms-tarificacion");
                    return true;
                }
            default:
                try {
                    pacientes.porRut(RUT);
                    return false;
                } catch (ServicioNoDisponibleException e) {
                    assertThat(e.servicio()).isEqualTo("ms-pacientes");
                    return true;
                }
        }
    }

    private static Paciente paciente() {
        return new Paciente(RUT, "Paciente de prueba", LocalDate.of(1990, 1, 1),
                TipoPrevision.PARTICULAR, null, false);
    }

    private void llamadasExitosas(Cliente c, int n) {
        c.responderOk();
        for (int i = 0; i < n; i++) {
            assertThat(llamarYDegradado(c)).as("llamada exitosa %d", i + 1).isFalse();
        }
    }

    private void llamadasFallidas(Cliente c, int n) {
        c.responderEstado(503);
        for (int i = 0; i < n; i++) {
            assertThat(llamarYDegradado(c)).as("llamada fallida %d", i + 1).isTrue();
        }
    }

    // ------------------------------------------------------------- umbrales del circuit breaker

    static Stream<Arguments> umbrales() {
        // Primero las exitosas y luego las fallidas: la tasa solo se evalúa desde la llamada 10.
        return Stream.of(
                // compartida: mínimo 10 llamadas, umbral 50 %, ventana 20
                Arguments.of(Cliente.TARIFICACION, 0, 9, State.CLOSED),
                Arguments.of(Cliente.TARIFICACION, 0, 10, State.OPEN),
                Arguments.of(Cliente.TARIFICACION, 6, 4, State.CLOSED),
                Arguments.of(Cliente.TARIFICACION, 5, 5, State.OPEN),
                Arguments.of(Cliente.TARIFICACION, 11, 9, State.CLOSED),
                Arguments.of(Cliente.TARIFICACION, 10, 10, State.OPEN),
                Arguments.of(Cliente.PACIENTES, 0, 9, State.CLOSED),
                Arguments.of(Cliente.PACIENTES, 0, 10, State.OPEN),
                Arguments.of(Cliente.PACIENTES, 6, 4, State.CLOSED),
                Arguments.of(Cliente.PACIENTES, 5, 5, State.OPEN),
                Arguments.of(Cliente.PACIENTES, 11, 9, State.CLOSED),
                Arguments.of(Cliente.PACIENTES, 10, 10, State.OPEN),
                // validadorPrevision: mismo mínimo y ventana, umbral 70 %
                Arguments.of(Cliente.VALIDADOR, 0, 9, State.CLOSED),
                Arguments.of(Cliente.VALIDADOR, 0, 10, State.OPEN),
                Arguments.of(Cliente.VALIDADOR, 5, 5, State.CLOSED),
                Arguments.of(Cliente.VALIDADOR, 4, 6, State.CLOSED),
                Arguments.of(Cliente.VALIDADOR, 3, 7, State.OPEN),
                Arguments.of(Cliente.VALIDADOR, 7, 13, State.CLOSED),
                Arguments.of(Cliente.VALIDADOR, 6, 14, State.OPEN));
    }

    @ParameterizedTest(name = "[{index}] {0}: {1} exitosas + {2} fallidas -> {3}")
    @MethodSource("umbrales")
    @DisplayName("Umbral de apertura: mínimo de llamadas, tasa de falla y ventana")
    void umbralDeApertura(Cliente c, int exitosas, int fallidas, State esperado) {
        llamadasExitosas(c, exitosas);
        llamadasFallidas(c, fallidas);

        assertThat(circuito(c).getState()).as("estado tras %d llamadas", exitosas + fallidas)
                .isEqualTo(esperado);
        log.info("{}: {} exitosas + {} fallidas -> {} (umbral {} %)", c.circuito, exitosas, fallidas,
                circuito(c).getState(), c.umbralFallaPct);
    }

    @ParameterizedTest
    @EnumSource(Cliente.class)
    @DisplayName("Una llamada fallida (503) = un registro en el circuito = una petición al servicio")
    void unaLlamadaFallidaUnRegistro(Cliente c) {
        int n = 7;
        llamadasFallidas(c, n);

        var metricas = circuito(c).getMetrics();
        log.info("{}: {} llamadas 503 -> fallidas={}, almacenadas={}, peticiones={}", c.circuito, n,
                metricas.getNumberOfFailedCalls(), metricas.getNumberOfBufferedCalls(), c.peticiones());
        assertThat(metricas.getNumberOfFailedCalls()).as("llamadas fallidas registradas").isEqualTo(n);
        assertThat(metricas.getNumberOfBufferedCalls()).as("llamadas registradas").isEqualTo(n);
        assertThat(metricas.getNumberOfSuccessfulCalls()).as("llamadas exitosas registradas").isZero();
        assertThat(c.peticiones()).as("peticiones recibidas por el servicio").isEqualTo(n);
        assertThat(circuito(c).getState()).as("7 llamadas, bajo el mínimo de 10").isEqualTo(State.CLOSED);
    }

    // ------------------------------------------------------------ circuito abierto y fallback

    @ParameterizedTest
    @EnumSource(Cliente.class)
    @DisplayName("Circuito abierto: rechaza sin llegar al servicio y aplica el fallback")
    void abiertoRechazaSinLlamar(Cliente c) {
        llamadasFallidas(c, 10);
        assertThat(circuito(c).getState()).isEqualTo(State.OPEN);
        int antes = c.peticiones();

        // El servicio ya está sano: si las llamadas llegaran, serían exitosas.
        c.responderOk();
        for (int i = 0; i < 5; i++) {
            assertThat(llamarYDegradado(c)).as("fallback con circuito abierto, llamada %d", i + 1).isTrue();
        }

        assertThat(c.peticiones()).as("peticiones que llegaron al servicio").isEqualTo(antes);
        assertThat(circuito(c).getMetrics().getNumberOfNotPermittedCalls()).isEqualTo(5L);
        assertThat(circuito(c).getState()).isEqualTo(State.OPEN);
    }

    @ParameterizedTest
    @EnumSource(Cliente.class)
    @DisplayName("Fallback ante 503: valor degradado (Validador) o ServicioNoDisponibleException")
    void fallbackAnte503(Cliente c) {
        llamadasFallidas(c, 1);
    }

    // --------------------------------------------------- recuperación: abierto -> semiabierto -> cerrado

    @ParameterizedTest
    @EnumSource(Cliente.class)
    @DisplayName("Tras la espera pasa solo a semiabierto; 3 llamadas exitosas lo cierran")
    void recuperacionAutomatica(Cliente c) {
        llamadasFallidas(c, 10);
        assertThat(circuito(c).getState()).isEqualTo(State.OPEN);

        await().atMost(Duration.ofMillis(c.esperaAbiertoMs + 2_000)).pollInterval(Duration.ofMillis(50))
                .untilAsserted(() -> assertThat(circuito(c).getState()).isEqualTo(State.HALF_OPEN));

        var abrio = transiciones.stream()
                .filter(e -> e.getStateTransition().getToState() == State.OPEN).findFirst().orElseThrow();
        var semiabrio = transiciones.stream()
                .filter(e -> e.getStateTransition().getToState() == State.HALF_OPEN).findFirst().orElseThrow();
        long esperaMs = Duration.between(abrio.getCreationTime(), semiabrio.getCreationTime()).toMillis();
        log.info("{}: abierto {} ms hasta semiabierto (configurado {} ms)", c.circuito, esperaMs, c.esperaAbiertoMs);
        // Margen de 100 ms por la hora de publicación del evento, que va tras fijar el estado.
        assertThat(esperaMs).as("espera en abierto ms").isBetween(c.esperaAbiertoMs - 100, c.esperaAbiertoMs + 1_000);

        c.responderOk();
        for (int i = 1; i <= 2; i++) {
            assertThat(llamarYDegradado(c)).isFalse();
            assertThat(circuito(c).getState()).as("tras %d de 3 llamadas permitidas", i).isEqualTo(State.HALF_OPEN);
        }
        assertThat(llamarYDegradado(c)).isFalse();
        assertThat(circuito(c).getState()).as("tras 3 llamadas exitosas").isEqualTo(State.CLOSED);
    }

    // --------------------------------------------------------------------- 404 no cuenta

    @ParameterizedTest
    @EnumSource(Cliente.class)
    @DisplayName("404 es respuesta del negocio: no cuenta como falla del circuito")
    void noEncontradoNoCuenta(Cliente c) {
        c.responderEstado(404);
        for (int i = 0; i < 20; i++) {
            try {
                // Tarificación no tiene 404 de negocio; su resultado no importa, sí el circuito.
                llamarYDegradado(c);
            } catch (RuntimeException e) {
                log.info("{}: 404 -> {}", c.circuito, e.toString());
            }
        }

        assertThat(circuito(c).getMetrics().getNumberOfFailedCalls()).as("fallas registradas").isZero();
        assertThat(circuito(c).getState()).isEqualTo(State.CLOSED);
    }

    // ---------------------------------------------------------------------------- timeouts

    @ParameterizedTest(name = "[{index}] {0}: latencia {1} ms, degradado={2}")
    @MethodSource("latencias")
    @DisplayName("Timeout de lectura de 2000 ms en tarificacion y pacientes")
    void timeoutDeLectura(Cliente c, int latenciaMs, boolean degradado) {
        c.responder(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                .withBody(c.cuerpoOk()).withFixedDelay(latenciaMs));

        long t0 = System.nanoTime();
        boolean fueDegradado = llamarYDegradado(c);
        long ms = (System.nanoTime() - t0) / 1_000_000;

        assertThat(fueDegradado).isEqualTo(degradado);
        if (degradado) {
            assertThat(ms).as("duración ms: corta en el timeout").isBetween(2000L, 2600L);
        } else {
            assertThat(ms).as("duración ms").isBetween((long) latenciaMs, 2500L);
        }
    }

    static Stream<Arguments> latencias() {
        return Stream.of(
                Arguments.of(Cliente.TARIFICACION, 1900, false),
                Arguments.of(Cliente.TARIFICACION, 2100, true),
                Arguments.of(Cliente.PACIENTES, 1900, false),
                Arguments.of(Cliente.PACIENTES, 2100, true));
    }

    // ---------------------------------------------------------------------------- reintento

    @Disabled("DEF-19: el reintento configurado nunca se ejecuta en tarificacion ni pacientes. "
            + "Ver Bitacora de Defectos E3.")
    @ParameterizedTest
    @EnumSource(value = Cliente.class, names = {"TARIFICACION", "PACIENTES"})
    @DisplayName("503: reintenta hasta 3 intentos antes del fallback")
    void reintentaAnte503(Cliente c) {
        c.responderEstado(503);

        long t0 = System.nanoTime();
        llamarYDegradado(c);
        long ms = (System.nanoTime() - t0) / 1_000_000;

        assertThat(c.peticiones()).as("maxAttempts %d", c.maxIntentos).isEqualTo(c.maxIntentos);
        // Esperas de 200 ms y 400 ms entre los 3 intentos.
        assertThat(ms).as("duración ms").isBetween(600L, 1500L);
    }

    @Disabled("DEF-19: el reintento configurado nunca se ejecuta en tarificacion ni pacientes. "
            + "Ver Bitacora de Defectos E3.")
    @ParameterizedTest
    @EnumSource(value = Cliente.class, names = {"TARIFICACION", "PACIENTES"})
    @DisplayName("Conexión reiniciada (error de red): reintenta hasta 3 intentos antes del fallback")
    void reintentaAnteErrorDeRed(Cliente c) {
        c.responder(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER));

        llamarYDegradado(c);

        assertThat(c.peticiones()).as("maxAttempts %d", c.maxIntentos).isEqualTo(c.maxIntentos);
    }

    @ParameterizedTest
    @EnumSource(value = Cliente.class, names = {"TARIFICACION", "PACIENTES"})
    @DisplayName("404: no se reintenta")
    void noEncontradoNoSeReintenta(Cliente c) {
        c.responderEstado(404);

        try {
            llamarYDegradado(c);
        } catch (RuntimeException e) {
            log.info("{}: 404 -> {}", c.circuito, e.toString());
        }

        assertThat(c.peticiones()).isEqualTo(1);
    }
}
