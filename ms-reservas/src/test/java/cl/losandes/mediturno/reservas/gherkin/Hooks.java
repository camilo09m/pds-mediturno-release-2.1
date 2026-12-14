package cl.losandes.mediturno.reservas.gherkin;

import io.cucumber.java.After;
import io.cucumber.java.Before;
import io.restassured.RestAssured;
import io.restassured.config.HttpClientConfig;

public class Hooks {

    @Before
    public void configurarEscenario() {
        RestAssured.baseURI = System.getProperty(
                "mediturno.base-url",
                "http://localhost:8082"
        );

        RestAssured.config = RestAssured.config().httpClient(HttpClientConfig.httpClientConfig()
                .setParam("http.connection.timeout", 5_000)
                .setParam("http.socket.timeout", 15_000)
                .setParam("http.conn-manager.timeout", 5_000L));
        RestAssured.enableLoggingOfRequestAndResponseIfValidationFails();
    }

    @After
    public void limpiarEscenario() {
        RestAssured.reset();
    }
}
