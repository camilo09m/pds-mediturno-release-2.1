package cl.losandes.mediturno.reservas.contrato;

import au.com.dius.pact.consumer.MockServer;
import au.com.dius.pact.consumer.dsl.PactDslJsonBody;
import au.com.dius.pact.consumer.dsl.PactDslWithProvider;
import au.com.dius.pact.consumer.junit5.PactConsumerTestExt;
import au.com.dius.pact.consumer.junit5.PactTestFor;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.RequestResponsePact;
import au.com.dius.pact.core.model.annotations.Pact;
import au.com.dius.pact.core.model.annotations.PactDirectory;
import cl.losandes.mediturno.reservas.dominio.Especialidad;
import cl.losandes.mediturno.reservas.dominio.Paciente;
import cl.losandes.mediturno.reservas.dominio.Tarifa;
import cl.losandes.mediturno.reservas.dominio.TipoPrevision;
import cl.losandes.mediturno.reservas.dominio.TramoFonasa;
import cl.losandes.mediturno.reservas.infraestructura.clientes.ConfiguracionClientes;
import cl.losandes.mediturno.reservas.infraestructura.clientes.TarificadorHttp;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Contrato consumidor ms-reservas → ms-tarificacion (E3-07).
 *
 * <p>Fija lo que ms-reservas envía y los campos de la respuesta que efectivamente usa. Los
 * valores de la respuesta van con comparadores de tipo: el contrato exige la forma, no un
 * monto concreto, para que un cambio de tarifa no rompa el pacto pero un campo renombrado
 * o de otro tipo sí. Se ejercita el cliente real de producción ({@link TarificadorHttp}).</p>
 *
 * <p>El pacto se escribe en {@code contratos/pacts/}, en la raíz del repositorio, desde donde
 * lo leen las pruebas del proveedor.</p>
 */
@ExtendWith(PactConsumerTestExt.class)
@PactTestFor(providerName = "ms-tarificacion", pactVersion = PactSpecVersion.V3)
@PactDirectory("../contratos/pacts")
class TarificacionPactTest {

    private static PactDslJsonBody solicitud() {
        PactDslJsonBody cuerpo = new PactDslJsonBody();
        cuerpo.object("paciente")
                .stringType("rut", "5.555.555-5")
                // El RestClient de producción serializa las fechas como arreglos de números.
                .array("fechaNacimiento").integerType(1986).integerType(9).integerType(17).closeArray()
                .asBody()
                .stringValue("prevision", "FONASA")
                .stringValue("tramoFonasa", "B")
                .closeObject();
        cuerpo.stringValue("especialidad", "MEDICINA_GENERAL")
                .array("fechaHoraAtencion")
                    .integerType(2026).integerType(12).integerType(16).integerType(9).integerType(0)
                .closeArray();
        return cuerpo;
    }

    @Pact(consumer = "ms-reservas")
    RequestResponsePact tarificarFonasa(PactDslWithProvider builder) {
        return builder
                .uponReceiving("una solicitud de tarificación para un paciente FONASA B")
                .path("/api/tarificacion/calcular")
                .method("POST")
                .headers("Content-Type", "application/json")
                .body(solicitud())
                .willRespondWith()
                .status(200)
                .headers(java.util.Map.of("Content-Type", "application/json"))
                .body(new PactDslJsonBody()
                        .integerType("arancelBase", 25000)
                        .integerType("recargoUrgencia", 0)
                        .integerType("recargoHorarioExtendido", 0)
                        .integerType("arancelBruto", 25000)
                        .integerType("bonificacion", 22500)
                        .stringType("descuentoAplicado", "NINGUNO")
                        .integerType("montoDescuento", 0)
                        .integerType("copago", 2500))
                .toPact();
    }

    @Test
    @PactTestFor(pactMethod = "tarificarFonasa")
    @DisplayName("ms-reservas obtiene arancel bruto y copago de ms-tarificacion")
    void tarificarFonasa(MockServer servidor) {
        // El mismo RestClient que arma producción: mismas opciones de serialización.
        TarificadorHttp cliente = new TarificadorHttp(
                new ConfiguracionClientes().clienteTarificacion(servidor.getUrl(), 1000, 2000));
        Paciente paciente = new Paciente("5.555.555-5", "Rosa Fuentes Aravena",
                LocalDate.of(1986, 9, 17), TipoPrevision.FONASA, TramoFonasa.B, false);

        Tarifa tarifa = cliente.tarificar(paciente, Especialidad.MEDICINA_GENERAL,
                LocalDateTime.of(2026, 12, 16, 9, 0), LocalDateTime.of(2026, 12, 10, 12, 0));

        assertThat(tarifa.arancelBruto()).isEqualTo(25000);
        assertThat(tarifa.copago()).isEqualTo(2500);
    }
}
