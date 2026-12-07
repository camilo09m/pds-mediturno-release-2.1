package cl.losandes.mediturno.reservas.integracion;

import cl.losandes.mediturno.reservas.aplicacion.ValidadorPrevision;
import cl.losandes.mediturno.reservas.aplicacion.ValidadorPrevision.Resultado;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.io.IOException;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Configuración de Toxiproxy (E3-19): una ejecución de control sin falla y una falla simple
 * de latencia sobre el Validador de Previsión, que se agrega y se quita desde la prueba.
 *
 * <p>Esperado, de {@code application.yml} y {@code ValidadorPrevisionHttp}: timeout de
 * lectura de 3000 ms; ante timeout el Validador degrada a "no verificado".</p>
 */
class ToxiproxyControlIT extends BaseToxiproxy {

    @Autowired
    ValidadorPrevision cliente;

    private void servicioResponde() {
        VALIDADOR_REAL.stubFor(get(urlEqualTo(RUTA)).willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(AFILIADO)));
    }

    private record Medida(Resultado resultado, long ms) { }

    private Medida validarMidiendo() {
        long t0 = System.nanoTime();
        Resultado r = cliente.validar(RUT);
        return new Medida(r, (System.nanoTime() - t0) / 1_000_000);
    }

    @Test
    @DisplayName("Control sin toxic: pasa por el proxy, verificado y bajo el timeout")
    void controlSinToxic() {
        servicioResponde();
        registrarToxics("control sin toxic");

        Medida m = validarMidiendo();

        assertThat(m.resultado().verificado()).isTrue();
        assertThat(m.resultado().afiliado()).isTrue();
        // FONASA solo puede venir del doble: confirma que la respuesta atravesó el proxy.
        assertThat(m.resultado().prevision()).isEqualTo("FONASA");
        assertThat(m.ms()).as("duración ms").isLessThan(1500L);
    }

    @Test
    @DisplayName("Latencia 3100 ms: supera el timeout de 3000 ms y degrada a no verificado")
    void latenciaSuperaElTimeout() throws IOException {
        servicioResponde();
        agregarLatencia("latencia", 3100);

        Medida m = validarMidiendo();

        assertThat(m.resultado().verificado()).as("degradado").isFalse();
        // Corta en el timeout de lectura, no espera la respuesta demorada.
        assertThat(m.ms()).as("duración ms").isBetween(3000L, 3600L);
    }

    @Test
    @DisplayName("Quitar el toxic restablece el servicio: vuelve a verificar")
    void quitarElToxicRestablece() throws IOException {
        servicioResponde();
        agregarLatencia("latencia", 3100);
        assertThat(validarMidiendo().resultado().verificado()).as("con toxic").isFalse();

        quitarToxic("latencia");
        Medida m = validarMidiendo();

        assertThat(m.resultado().verificado()).as("sin toxic").isTrue();
        assertThat(m.ms()).as("duración ms").isLessThan(1500L);
    }
}
