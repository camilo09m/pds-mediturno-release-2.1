package cl.losandes.mediturno.reservas.integracion;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Base de las pruebas de integración de la E3 (E3-10): arranca el contexto completo de
 * ms-reservas contra PostgreSQL, Redis y Kafka reales, en contenedores efímeros.
 *
 * <p>Los contenedores se inician una sola vez por ejecución, en el bloque estático, y los
 * comparten todas las pruebas que heredan de esta clase. Ryuk los elimina al terminar la
 * JVM: no queda nada levantado ni hay que limpiar a mano. El esquema lo crea Hibernate en
 * cada ejecución ({@code create-drop}), así que cada corrida parte de una base vacía.</p>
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
