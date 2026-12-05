package cl.losandes.mediturno.tarificacion.contrato;

import au.com.dius.pact.provider.junit5.HttpTestTarget;
import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.loader.PactFolder;
import cl.losandes.mediturno.tarificacion.api.MsTarificacionApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * Verificación del proveedor ms-tarificacion contra el pacto que publica ms-reservas
 * (E3-08). Levanta la aplicación real en un puerto aleatorio y reproduce cada
 * interacción del pacto contra ella. ms-tarificacion no tiene base de datos ni estados.
 */
@SpringBootTest(classes = MsTarificacionApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Provider("ms-tarificacion")
@PactFolder("../contratos/pacts")
class TarificacionProveedorPactIT {

    @LocalServerPort int puerto;

    @BeforeEach
    void apuntar(PactVerificationContext contexto) {
        contexto.setTarget(new HttpTestTarget("localhost", puerto));
    }

    @TestTemplate
    @ExtendWith(PactVerificationInvocationContextProvider.class)
    void verificarInteraccion(PactVerificationContext contexto) {
        contexto.verifyInteraction();
    }
}
