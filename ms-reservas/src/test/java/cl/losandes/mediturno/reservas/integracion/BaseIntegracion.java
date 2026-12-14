package cl.losandes.mediturno.reservas.integracion;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import cl.losandes.mediturno.reservas.aplicacion.RepositorioPacientes;
import cl.losandes.mediturno.reservas.aplicacion.TarificadorPort;
import cl.losandes.mediturno.reservas.dominio.Paciente;
import cl.losandes.mediturno.reservas.dominio.Tarifa;
import cl.losandes.mediturno.reservas.dominio.TipoPrevision;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.MockReset;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Base de las pruebas de integración de la E3 (E3-10): arranca el contexto completo de
 * ms-reservas contra PostgreSQL, Redis y Kafka reales, en contenedores efímeros.
 *
 * <p>Los contenedores se inician una sola vez por ejecución, en el bloque estático, y los
 * comparten todas las pruebas que heredan de esta clase. Ryuk los elimina al terminar la
 * JVM: no queda nada levantado ni hay que limpiar a mano. El esquema lo crea Hibernate en
 * cada ejecución ({@code create-drop}), así que cada corrida parte de una base vacía.</p>
 *
 * <p>Lo único que se reemplaza son los dos servicios vecinos (padrón de ms-pacientes y
 * ms-tarificacion), que no son parte de lo que se prueba aquí: la dependencia bajo prueba
 * es la base de datos. Todo paciente existe y es PARTICULAR, para que la reserva no pase
 * por el Validador de Previsión.</p>
 *
 * <p>Se inician en secuencia, y no en paralelo, para medir el tiempo de arranque de cada
 * contenedor por separado: es evidencia de la sección 5.1 del informe.</p>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                // Una tarea programada que corre sola durante la suite es fuente de flakiness.
                "mediturno.vencimiento-ofertas.habilitado=false",
                // Los servicios vecinos no participan en estas pruebas.
                "mediturno.clientes.tarificacion.url=http://localhost:9",
                "mediturno.clientes.pacientes.url=http://localhost:9",
                "mediturno.clientes.validador-prevision.url=http://localhost:9",
                "spring.jpa.hibernate.ddl-auto=create-drop"
        })
@ActiveProfiles("integracion")
// Todas las clases comparten el mismo contexto, base y dobles: se ejecutan una tras otra,
// no en paralelo, para que una no altere los datos ni los dobles que usa otra.
@ResourceLock("contexto-integracion")
public abstract class BaseIntegracion {

    private static final Logger log = LoggerFactory.getLogger(BaseIntegracion.class);

    static final String IMAGEN_POSTGRES = "postgres:16-alpine";
    static final String IMAGEN_REDIS = "redis:7-alpine";
    static final String IMAGEN_KAFKA = "confluentinc/cp-kafka:7.7.0";

    /** Tiempo de arranque de cada contenedor, en milisegundos, en el orden en que partieron. */
    static final Map<String, Long> ARRANQUE_MS = new LinkedHashMap<>();

    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>(DockerImageName.parse(IMAGEN_POSTGRES))
                    .withDatabaseName("mediturno_reservas")
                    .withUsername("mediturno")
                    .withPassword("mediturno");

    @ServiceConnection(name = "redis")
    static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse(IMAGEN_REDIS))
                    .withExposedPorts(6379);

    @ServiceConnection
    static final KafkaContainer KAFKA =
            new KafkaContainer(DockerImageName.parse(IMAGEN_KAFKA));

    /** Arancel y copago fijos que devuelve el tarificador reemplazado. */
    static final Tarifa TARIFA = new Tarifa(25_000L, 2_500L);

    @MockBean(reset = MockReset.NONE) RepositorioPacientes padron;
    @MockBean(reset = MockReset.NONE) TarificadorPort tarificador;

    @BeforeEach
    void vecinosReemplazados() {
        when(padron.porRut(anyString())).thenAnswer(inv -> Optional.of(new Paciente(
                inv.getArgument(0), "Paciente de prueba", LocalDate.of(1990, 1, 1),
                TipoPrevision.PARTICULAR, null, false)));
        when(tarificador.tarificar(any(), any(), any(), any())).thenReturn(TARIFA);
    }

    static {
        iniciar(IMAGEN_POSTGRES, POSTGRES);
        iniciar(IMAGEN_REDIS, REDIS);
        iniciar(IMAGEN_KAFKA, KAFKA);
    }

    private static void iniciar(String imagen, GenericContainer<?> contenedor) {
        long t0 = System.nanoTime();
        contenedor.start();
        long ms = (System.nanoTime() - t0) / 1_000_000;
        ARRANQUE_MS.put(imagen, ms);
        log.info("Contenedor {} iniciado en {} ms", imagen, ms);
    }
}
