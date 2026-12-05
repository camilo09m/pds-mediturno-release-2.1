package cl.losandes.mediturno.reservas.contrato;

import au.com.dius.pact.consumer.MockServer;
import au.com.dius.pact.consumer.dsl.PactDslJsonArray;
import au.com.dius.pact.consumer.dsl.PactDslJsonBody;
import au.com.dius.pact.consumer.dsl.PactDslWithProvider;
import au.com.dius.pact.consumer.junit5.PactConsumerTestExt;
import au.com.dius.pact.consumer.junit5.PactTestFor;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.RequestResponsePact;
import au.com.dius.pact.core.model.annotations.Pact;
import au.com.dius.pact.core.model.annotations.PactDirectory;
import cl.losandes.mediturno.reservas.dominio.Paciente;
import cl.losandes.mediturno.reservas.dominio.TipoPrevision;
import cl.losandes.mediturno.reservas.infraestructura.clientes.ConfiguracionClientes;
import cl.losandes.mediturno.reservas.infraestructura.clientes.RepositorioPacientesHttp;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Contrato consumidor ms-reservas → ms-pacientes (E3-07).
 *
 * <p>Tres interacciones, las que ms-reservas usa del padrón: paciente existente, paciente
 * inexistente (404, que el consumidor traduce a "no existe" y no a error) y listado. Los
 * estados del proveedor indican qué datos deben existir antes de cada interacción.</p>
 */
@ExtendWith(PactConsumerTestExt.class)
@PactTestFor(providerName = "ms-pacientes", pactVersion = PactSpecVersion.V3)
@PactDirectory("../contratos/pacts")
class PacientesPactTest {

    private static final Map<String, String> JSON = Map.of("Content-Type", "application/json");

    private static PactDslJsonBody paciente(PactDslJsonBody cuerpo) {
        return cuerpo
                .stringType("rut", "5.555.555-5")
                .stringType("nombre", "Rosa Fuentes Aravena")
                .date("fechaNacimiento", "yyyy-MM-dd")
                .stringMatcher("prevision", "FONASA|ISAPRE|PARTICULAR", "FONASA")
                .stringMatcher("tramoFonasa", "A|B|C|D", "B")
                .booleanType("convenioEmpresa", false);
    }

    @Pact(consumer = "ms-reservas")
    RequestResponsePact pacienteExistente(PactDslWithProvider builder) {
        return builder
                .given("existe el paciente 5.555.555-5")
                .uponReceiving("una consulta por un paciente del padrón")
                .path("/api/pacientes/5.555.555-5")
                .method("GET")
                .willRespondWith()
                .status(200)
                .headers(JSON)
                .body(paciente(new PactDslJsonBody()))
                .toPact();
    }

    @Pact(consumer = "ms-reservas")
    RequestResponsePact pacienteInexistente(PactDslWithProvider builder) {
        return builder
                .given("no existe el paciente 99.999.999-9")
                .uponReceiving("una consulta por un RUT que no está en el padrón")
                .path("/api/pacientes/99.999.999-9")
                .method("GET")
                .willRespondWith()
                .status(404)
                .toPact();
    }

    @Pact(consumer = "ms-reservas")
    RequestResponsePact listado(PactDslWithProvider builder) {
        return builder
                .given("existe el paciente 5.555.555-5")
                .uponReceiving("una consulta por el padrón completo")
                .path("/api/pacientes")
                .method("GET")
                .willRespondWith()
                .status(200)
                .headers(JSON)
                .body(PactDslJsonArray.arrayMinLike(1)
                        .stringType("rut", "5.555.555-5")
                        .stringType("nombre", "Rosa Fuentes Aravena")
                        .date("fechaNacimiento", "yyyy-MM-dd")
                        .stringMatcher("prevision", "FONASA|ISAPRE|PARTICULAR", "FONASA")
                        .booleanType("convenioEmpresa", false)
                        .closeObject())
                .toPact();
    }

    private static RepositorioPacientesHttp cliente(MockServer servidor) {
        // El mismo RestClient que arma producción.
        return new RepositorioPacientesHttp(
                new ConfiguracionClientes().clientePacientes(servidor.getUrl(), 1000, 2000));
    }

    @Test
    @PactTestFor(pactMethod = "pacienteExistente")
    @DisplayName("un paciente existente llega con todos los campos que usa ms-reservas")
    void pacienteExistente(MockServer servidor) {
        Optional<Paciente> p = cliente(servidor).porRut("5.555.555-5");

        assertThat(p).isPresent();
        assertThat(p.get().prevision()).isEqualTo(TipoPrevision.FONASA);
    }

    @Test
    @PactTestFor(pactMethod = "pacienteInexistente")
    @DisplayName("un 404 del padrón se traduce en paciente inexistente, no en error")
    void pacienteInexistente(MockServer servidor) {
        assertThat(cliente(servidor).porRut("99.999.999-9")).isEmpty();
    }

    @Test
    @PactTestFor(pactMethod = "listado")
    @DisplayName("el padrón completo llega como lista de pacientes")
    void listado(MockServer servidor) {
        List<Paciente> todos = cliente(servidor).todos();

        assertThat(todos).isNotEmpty();
    }
}
