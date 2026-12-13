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
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.springboot3.circuitbreaker.autoconfigure.CircuitBreakerAutoConfiguration;
import io.github.resilience4j.springboot3.retry.autoconfigure.RetryAutoConfiguration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.aop.AopAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Timeout de conexión (1000 ms, {@code timeout-conexion-ms} en {@code application.yml}) de los
 * tres clientes HTTP de ms-reservas: Validador de Previsión, ms-tarificacion y ms-pacientes.
 *
 * <p>Cómo se produce la falla: un {@link ServerSocket} con cola de espera de 1 que nunca
 * llama a {@code accept}. Se le hacen conexiones previas hasta llenar la cola; desde ese
 * momento el núcleo descarta los SYN nuevos y el cliente no completa el apretón de manos.
 * Toxiproxy no sirve para esto, porque acepta la conexión de inmediato.</p>
 *
 * <p>Dependencia de Linux: la prueba solo es válida en Linux con
 * {@code net.ipv4.tcp_abort_on_overflow=0}. Con 1, el núcleo responde RST cuando la cola
 * está llena y el cliente falla de inmediato con otra excepción, sin esperar el timeout.
 * Valores observados al registrar la evidencia: {@code tcp_abort_on_overflow=0},
 * {@code tcp_syncookies=1}, {@code somaxconn=4096}.</p>
 *
 * <p>Valores esperados, de {@code application.yml}: timeout de conexión de 1000 ms en los
 * tres clientes; reintento ante {@code ResourceAccessException} (2 intentos en el Validador,
 * 3 en tarificación y pacientes, con espera de 200 ms y factor 2); fallback: el Validador
 * degrada a "no verificado", tarificación y pacientes lanzan
 * {@link ServicioNoDisponibleException} con su servicio. Cada prueba exige el resultado
 * degradado y que la llamada tarde al menos el timeout de conexión y menos que el máximo
 * que permite la configuración (intentos por timeout más esperas del reintento, con
 * margen). No cuenta los intentos: eso lo cubren las pruebas de reintento.</p>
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
class ResilienciaConexionIT {

    private static final Logger log = LoggerFactory.getLogger(ResilienciaConexionIT.class);

    private static final String RUT = "11.111.111-1";
    private static final long MARGEN_MS = 1_000;

    /** Servidor que nunca acepta, con la cola de conexiones pendientes llena. */
    private static ServerSocket servidor;
    private static final List<Socket> preconexiones = new ArrayList<>();

    @DynamicPropertySource
    static void apuntarAlServidorSaturado(DynamicPropertyRegistry registro) {
        saturarServidor();
        String url = "http://127.0.0.1:" + servidor.getLocalPort();
        registro.add("mediturno.clientes.validador-prevision.url", () -> url);
        registro.add("mediturno.clientes.tarificacion.url", () -> url);
        registro.add("mediturno.clientes.pacientes.url", () -> url);
    }

    private static synchronized void saturarServidor() {
        if (servidor != null) {
            return;
        }
        try {
            InetAddress local = InetAddress.getLoopbackAddress();
            servidor = new ServerSocket(0, 1, local);
            // Se conecta hasta que una conexión ya no se completa: la cola está llena.
            for (int i = 0; i < 50; i++) {
                Socket s = new Socket();
                try {
                    s.connect(new InetSocketAddress(local, servidor.getLocalPort()), 300);
                    preconexiones.add(s);
                } catch (SocketTimeoutException e) {
                    s.close();
                    log.info("Cola llena tras {} conexiones previas, puerto {}", preconexiones.size(),
                            servidor.getLocalPort());
                    return;
                }
            }
            throw new IllegalStateException("La cola de conexiones no se llenó tras 50 conexiones: "
                    + "esta prueba requiere Linux con net.ipv4.tcp_abort_on_overflow=0");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @AfterAll
    static void liberarSockets() throws IOException {
        for (Socket s : preconexiones) {
            s.close();
        }
        preconexiones.clear();
        if (servidor != null) {
            servidor.close();
        }
    }

    @Value("${mediturno.clientes.validador-prevision.timeout-conexion-ms}") long conexionValidadorMs;
    @Value("${mediturno.clientes.tarificacion.timeout-conexion-ms}") long conexionTarificacionMs;
    @Value("${mediturno.clientes.pacientes.timeout-conexion-ms}") long conexionPacientesMs;

    @Value("${resilience4j.retry.instances.validadorPrevision.maxAttempts}") int intentosValidador;
    @Value("${resilience4j.retry.configs.compartida.maxAttempts}") int intentosCompartida;
    @Value("${resilience4j.retry.configs.compartida.waitDuration}") Duration esperaReintento;
    @Value("${resilience4j.retry.configs.compartida.exponentialBackoffMultiplier}") int factorEspera;

    @Autowired ValidadorPrevision validador;
    @Autowired TarificadorPort tarificador;
    @Autowired RepositorioPacientes pacientes;
    @Autowired CircuitBreakerRegistry circuitos;

    @BeforeEach
    void circuitosCerrados() {
        circuitos.getAllCircuitBreakers().forEach(cb -> cb.reset());
    }

    /** Máximo que permite la configuración: un timeout por intento, esperas entre intentos y margen. */
    private long maximoMs(long conexionMs, int intentos) {
        long esperas = 0;
        long espera = esperaReintento.toMillis();
        for (int i = 1; i < intentos; i++) {
            esperas += espera;
            espera *= factorEspera;
        }
        return intentos * conexionMs + esperas + MARGEN_MS;
    }

    private void verificarDuracion(String cliente, long ms, long conexionMs, int intentos) {
        long maximo = maximoMs(conexionMs, intentos);
        log.info("{}: degradó en {} ms (timeout de conexión {} ms, máximo permitido {} ms)", cliente, ms,
                conexionMs, maximo);
        assertThat(ms).as("%s: duración ms, no menos que el timeout de conexión", cliente)
                .isGreaterThanOrEqualTo(conexionMs);
        assertThat(ms).as("%s: duración ms, bajo el máximo de la configuración", cliente)
                .isLessThan(maximo);
    }

    @Test
    @DisplayName("Validador: sin conexión en 1000 ms degrada a no verificado")
    void validadorDegradaSinConexion() {
        long t0 = System.nanoTime();
        var resultado = validador.validar(RUT);
        long ms = (System.nanoTime() - t0) / 1_000_000;

        assertThat(resultado.verificado()).as("verificado").isFalse();
        verificarDuracion("validadorPrevision", ms, conexionValidadorMs, intentosValidador);
    }

    @Test
    @DisplayName("Tarificación: sin conexión en 1000 ms lanza ServicioNoDisponibleException")
    void tarificacionFallaSinConexion() {
        long t0 = System.nanoTime();
        assertThatThrownBy(() -> tarificador.tarificar(paciente(), Especialidad.values()[0],
                LocalDateTime.of(2026, 12, 14, 10, 0), LocalDateTime.of(2026, 12, 7, 9, 0)))
                .isInstanceOfSatisfying(ServicioNoDisponibleException.class,
                        e -> assertThat(e.servicio()).isEqualTo("ms-tarificacion"));
        long ms = (System.nanoTime() - t0) / 1_000_000;

        verificarDuracion("tarificacion", ms, conexionTarificacionMs, intentosCompartida);
    }

    @Test
    @DisplayName("Pacientes: sin conexión en 1000 ms lanza ServicioNoDisponibleException")
    void pacientesFallaSinConexion() {
        long t0 = System.nanoTime();
        assertThatThrownBy(() -> pacientes.porRut(RUT))
                .isInstanceOfSatisfying(ServicioNoDisponibleException.class,
                        e -> assertThat(e.servicio()).isEqualTo("ms-pacientes"));
        long ms = (System.nanoTime() - t0) / 1_000_000;

        verificarDuracion("pacientes", ms, conexionPacientesMs, intentosCompartida);
    }

    private static Paciente paciente() {
        return new Paciente(RUT, "Paciente de prueba", LocalDate.of(1990, 1, 1),
                TipoPrevision.PARTICULAR, null, false);
    }
}
