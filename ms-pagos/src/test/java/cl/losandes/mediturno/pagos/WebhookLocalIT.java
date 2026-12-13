package cl.losandes.mediturno.pagos;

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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.web.client.TestRestTemplate;
import com.fasterxml.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties="server.address=127.0.0.1")
@Testcontainers
class WebhookLocalIT {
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
    @Autowired TestRestTemplate http;
    @Autowired ObjectMapper json;
    String ruta="/api/webhooks/webpay";

    @ParameterizedTest
    @CsvSource({"101,AUTHORIZED,AUTORIZADO","102,FAILED,RECHAZADO","103,REVERSED,REVERTIDO","104,OTRO,DESCONOCIDO"})
    void entregaUnica(long id,String status,String estado) throws Exception {
        String orden="MT-"+id;
        var body=Map.of("buy_order",orden,"amount",9000,"authorization_code","QA","status",status);
        assertThat(http.postForObject(ruta,body,String.class)).contains("RECIBIDO");
        assertThat(http.postForObject(ruta,body,String.class)).contains("REPETIDO");
        assertThat(redis.getExpire("mediturno:webhook:"+orden+":QA")).isBetween(86330L,86400L);
        producer.flush();
        try(var c=lector("mediturno.pagos.confirmaciones")) {
            var tp=c.assignment().iterator().next();
            long end=c.endOffsets(Set.of(tp)).get(tp);
            List<String> vistos=new ArrayList<>();
            await().atMost(Duration.ofSeconds(15)).until(() -> {
                c.poll(Duration.ofMillis(500)).forEach(r -> {if(orden.equals(r.key())) vistos.add(r.value());});
                return c.position(tp)>=end;
            });
            assertThat(vistos).hasSize(1);
            var evento=json.readTree(vistos.get(0));
            assertThat(evento.path("estado").asText()).isEqualTo(estado);
            assertThat(evento.path("idReserva").asLong()).isEqualTo(id);
            assertThat(evento.path("monto").asLong()).isEqualTo(9000);
            assertThat(evento.path("confirmacionId").asText()).isNotBlank();
        }
    }

    @Test void invalido() {
        assertThat(http.postForEntity(ruta,Map.of("buy_order","MT-999"),String.class).getStatusCode().value()).isEqualTo(400);
        assertThat(redis.keys("mediturno:webhook:MT-999:*")).isEmpty();
    }
}
