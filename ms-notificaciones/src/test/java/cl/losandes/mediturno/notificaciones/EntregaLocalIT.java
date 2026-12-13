package cl.losandes.mediturno.notificaciones;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import java.time.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.*;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.junit.jupiter.Container;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.apache.kafka.clients.consumer.*;
import org.apache.kafka.common.TopicPartition;
import java.util.*;
import static org.awaitility.Awaitility.await;
import org.apache.kafka.clients.admin.Admin;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.DynamicPropertyRegistry;
import com.github.tomakehurst.wiremock.WireMockServer;
import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

@SpringBootTest
@Testcontainers
class EntregaLocalIT {
    @Container @ServiceConnection
    static KafkaContainer kafka = new KafkaContainer(org.testcontainers.utility.DockerImageName.parse("confluentinc/cp-kafka:7.7.0"));
    @Container @ServiceConnection(name="redis")
    static GenericContainer<?> cache = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
    @Autowired StringRedisTemplate redis;
    @Autowired KafkaTemplate<String,String> producer;

    KafkaConsumer<String,String> lector(String topic) {
        var c = new KafkaConsumer<String,String>(Map.of("bootstrap.servers",kafka.getBootstrapServers(),
                "key.deserializer","org.apache.kafka.common.serialization.StringDeserializer",
                "value.deserializer","org.apache.kafka.common.serialization.StringDeserializer",
                "enable.auto.commit",false));
        c.assign(List.of(new TopicPartition(topic,0)));
        c.seekToBeginning(c.assignment());
        return c;
    }
    static WireMockServer proveedor=new WireMockServer(options().dynamicPort().bindAddress("127.0.0.1"));
    static final String EVENTO="mediturno.reservas.eventos";
    static final String PEDIDO="mediturno.notificaciones.solicitudes";
    @DynamicPropertySource static void url(DynamicPropertyRegistry r) {
        proveedor.start();
        r.add("mediturno.clientes.mensajeria.url", () -> "http://127.0.0.1:"+proveedor.port());
    }
    @org.junit.jupiter.api.AfterAll static void fin() { proveedor.stop(); }
    @org.junit.jupiter.api.BeforeEach void inicio() { proveedor.resetAll(); }

    void procesar(String topic,String clave,String body) throws Exception {
        var m=producer.send(topic,clave,body).get(20,java.util.concurrent.TimeUnit.SECONDS).getRecordMetadata();
        var tp=new TopicPartition(topic,m.partition());
        try(var admin=Admin.create(Map.of("bootstrap.servers",kafka.getBootstrapServers()))) {
            await().atMost(Duration.ofSeconds(35)).until(() -> {
                var o=admin.listConsumerGroupOffsets("ms-notificaciones").partitionsToOffsetAndMetadata().get().get(tp);
                return o!=null && o.offset()>m.offset();
            });
        }
        System.out.println("Offset confirmado tras "+tp+"@"+m.offset()+" clave="+clave);
    }

    String solicitud(String id) {
        return "{\"solicitudId\":\""+id+"\",\"canal\":\"SMS\",\"rutPaciente\":\"QA\",\"cuerpo\":\"Aviso\"}";
    }

    @ParameterizedTest @ValueSource(strings={EVENTO,PEDIDO})
    void duplicado(String topic) throws Exception {
        proveedor.stubFor(post("/mensajes").willReturn(ok()));
        String id="ok-"+topic;
        String body=topic.equals(EVENTO) ? "{\"eventoId\":\""+id+"\",\"tipo\":\"CONFIRMADA\",\"rutPaciente\":\"QA\",\"especialidad\":\"QA\"}" : solicitud(id);
        procesar(topic,id,body);
        procesar(topic,id,body);
        proveedor.verify(1,postRequestedFor(urlEqualTo("/mensajes")).withRequestBody(matchingJsonPath("$.destinatario",equalTo("QA"))));
        assertThat(redis.getExpire("mediturno:notificado:"+id)).isBetween(86300L,86400L);
    }

    @ParameterizedTest @ValueSource(strings={"503","timeout"})
    void recuperacion(String modo) throws Exception {
        proveedor.stubFor(post("/mensajes").inScenario(modo).whenScenarioStateIs("Started")
                .willReturn(modo.equals("503") ? aResponse().withStatus(503) : ok().withFixedDelay(3500)).willSetStateTo("bien"));
        proveedor.stubFor(post("/mensajes").inScenario(modo).whenScenarioStateIs("bien").willReturn(ok()));
        procesar(PEDIDO,modo,solicitud(modo));
        proveedor.verify(2,postRequestedFor(urlEqualTo("/mensajes")));
        assertThat(redis.hasKey("mediturno:notificado:"+modo)).isTrue();
    }

    @ParameterizedTest @ValueSource(strings={EVENTO,PEDIDO,"cuota"})
    void dlq(String caso) throws Exception {
        boolean cuota=caso.equals("cuota");
        String topic=cuota ? PEDIDO : caso;
        proveedor.stubFor(post("/mensajes").willReturn(aResponse().withStatus(429)));
        String body=cuota ? solicitud(caso) : "{roto";
        procesar(topic,caso,body);
        try(var c=lector(topic+".dlq")) {
            await().atMost(Duration.ofSeconds(15)).until(() -> {
                for(var r:c.poll(Duration.ofMillis(500))) if(caso.equals(r.key()) && body.equals(r.value())) return true;
                return false;
            });
        }
        proveedor.verify(cuota?1:0,postRequestedFor(urlEqualTo("/mensajes")));
        assertThat(redis.hasKey("mediturno:notificado:"+caso)).isFalse();
    }
}
