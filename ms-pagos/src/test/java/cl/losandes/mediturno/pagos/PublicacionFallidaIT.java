package cl.losandes.mediturno.pagos;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import java.time.*;
import cl.losandes.mediturno.pagos.api.WebhookWebpayRequest;
import cl.losandes.mediturno.pagos.mensajeria.PublicadorPagos;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import com.fasterxml.jackson.databind.ObjectMapper;
import static org.mockito.Mockito.*;
import java.util.concurrent.CompletableFuture;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.*;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.junit.jupiter.Container;

@SpringBootTest(properties="spring.kafka.bootstrap-servers=127.0.0.1:1")
@Testcontainers
class PublicacionFallidaIT {
    @Container @ServiceConnection(name="redis")
    static GenericContainer<?> cache = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
    @Autowired StringRedisTemplate redis;
    @Autowired ObjectMapper json;

    @Test void reentregaTrasFalloAsincrono() {
        KafkaTemplate<String,String> kafka=mock(KafkaTemplate.class);
        when(kafka.send(anyString(),anyString(),anyString()))
            .thenReturn(CompletableFuture.failedFuture(new org.apache.kafka.common.errors.TimeoutException("QA")))
            .thenReturn(CompletableFuture.completedFuture(null));
        var p=new PublicadorPagos(kafka,redis,json);
        var pago=new WebhookWebpayRequest("MT-501","QA",500,"AUTHORIZED","QA",null);
        System.out.println("Entrega con future fallido="+p.publicar(pago)+" TTL="+redis.getExpire("mediturno:webhook:MT-501:QA"));
        p.publicar(pago);
        verify(kafka,times(2)).send(anyString(),anyString(),anyString());
    }
}
