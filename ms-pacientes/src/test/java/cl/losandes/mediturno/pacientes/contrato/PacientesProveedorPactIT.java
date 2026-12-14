package cl.losandes.mediturno.pacientes.contrato;

import au.com.dius.pact.provider.junit5.HttpTestTarget;
import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.State;
import au.com.dius.pact.provider.junitsupport.loader.PactFolder;
import cl.losandes.mediturno.pacientes.infraestructura.PadronService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.PostgreSQLContainer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.annotation.DirtiesContext;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verificación del proveedor ms-pacientes contra el pacto que publica ms-reservas (E3-08).
 *
 * <p>Levanta la aplicación real contra un PostgreSQL efímero, con el padrón de ejemplo
 * cargado al arrancar. Los estados del proveedor comprueban que el dato que la
 * interacción supone existe, o no existe, antes de reproducirla.</p>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.jpa.hibernate.ddl-auto=create-drop")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Provider("ms-pacientes")
@PactFolder("../contratos/pacts")
class PacientesProveedorPactIT {

    @TestConfiguration(proxyBeanMethods = false)
    static class BaseDeDatos {
        @Bean
        @ServiceConnection
        PostgreSQLContainer<?> postgres() {
            return new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"))
                    .withDatabaseName("mediturno_pacientes")
                    .withUsername("mediturno")
                    .withPassword("mediturno");
        }
    }

    @LocalServerPort int puerto;
    @Autowired PadronService padron;

    @BeforeEach
    void apuntar(PactVerificationContext contexto) {
        contexto.setTarget(new HttpTestTarget("localhost", puerto));
    }

    @TestTemplate
    @ExtendWith(PactVerificationInvocationContextProvider.class)
    void verificarInteraccion(PactVerificationContext contexto) {
        contexto.verifyInteraction();
    }

    @State("existe el paciente 5.555.555-5")
    void existePaciente() {
        assertThat(padron.porRut("5.555.555-5")).as("padrón de ejemplo cargado").isPresent();
    }

    @State("no existe el paciente 99.999.999-9")
    void noExistePaciente() {
        assertThat(padron.porRut("99.999.999-9")).isEmpty();
    }
}
