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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.aop.AopAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Virtualización del Validador de Previsión con WireMock (E3-13).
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
}
