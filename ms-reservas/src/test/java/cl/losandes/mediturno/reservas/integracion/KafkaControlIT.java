package cl.losandes.mediturno.reservas.integracion;

import cl.losandes.mediturno.reservas.aplicacion.ReservaService;
import cl.losandes.mediturno.reservas.aplicacion.eventos.Topics;
import cl.losandes.mediturno.reservas.dominio.EstadoReserva;
import cl.losandes.mediturno.reservas.dominio.Reserva;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Ambiente de Kafka y evento de control (E3-16).
 *
 * <p>Comprueba que el broker efímero arranca con los seis topics del sistema (tres más su
 * cola de mensajes muertos) y que un mensaje válido publicado en
 * {@code mediturno.pagos.confirmaciones} produce el efecto esperado: la reserva queda
 * CONFIRMADA y ms-reservas emite el evento CONFIRMADA en {@code mediturno.reservas.eventos}.</p>
 */
class KafkaControlIT extends BaseIntegracion {

    private static final Logger log = LoggerFactory.getLogger(KafkaControlIT.class);
    private static final Duration ESPERA = Duration.ofSeconds(30);

    @Autowired ReservaService servicio;
    @Autowired StringRedisTemplate redis;

    @Test
    @DisplayName("los seis topics existen (tres más su .dlq) con 3 particiones y 1 réplica")
    void topicsDelSistema() {
        List<String> topics = List.of(
                Topics.RESERVAS_EVENTOS, Topics.dlqDe(Topics.RESERVAS_EVENTOS),
                Topics.NOTIFICACIONES_SOLICITUDES, Topics.dlqDe(Topics.NOTIFICACIONES_SOLICITUDES),
                Topics.PAGOS_CONFIRMACIONES, Topics.dlqDe(Topics.PAGOS_CONFIRMACIONES));

        log.info("[kafka-control] imagen={} servidores={}", IMAGEN_KAFKA, KafkaPrueba.servidores());
        for (String topic : topics) {
            TopicDescription d = KafkaPrueba.describir(topic);
            int replicas = d.partitions().get(0).replicas().size();
            log.info("[kafka-control] topic={} particiones={} replicas={}",
                    topic, d.partitions().size(), replicas);
            // Valores de application.yml: mediturno.kafka.particiones=3, replicas=1.
            assertThat(d.partitions()).as("particiones de %s", topic).hasSize(3);
            assertThat(d.partitions()).allSatisfy(p ->
                    assertThat(p.replicas()).as("réplicas de %s", topic).hasSize(1));
        }
        // Evidencia del lado del broker: una línea por partición creada de los topics del sistema.
        KAFKA.getLogs().lines()
                .filter(l -> l.contains("Created log for partition mediturno."))
                .forEach(l -> log.info("[broker] {}", l.strip()));
    }

    @Test
    @DisplayName("control: un pago AUTORIZADO válido confirma la reserva y emite el evento CONFIRMADA")
    void eventoDeControl() {
        Reserva reserva = ReservasDePrueba.crear(servicio);
        assertThat(reserva.estado()).isEqualTo(EstadoReserva.BORRADOR);
        String confirmacionId = UUID.randomUUID().toString();
        String carga = KafkaPrueba.confirmacionPago(confirmacionId, reserva.id(), "AUTORIZADO");

        RecordMetadata enviado = KafkaPrueba.publicar(Topics.PAGOS_CONFIRMACIONES,
                "MT-%06d".formatted(reserva.id()), carga);
        log.info("[kafka-control] publicado {}-{}@{} confirmacionId={} reserva={}",
                enviado.topic(), enviado.partition(), enviado.offset(), confirmacionId, reserva.id());
        KafkaPrueba.esperarConsumo(enviado, ESPERA);

        assertThat(servicio.exigir(reserva.id()).estado()).isEqualTo(EstadoReserva.CONFIRMADA);
        List<ConsumerRecord<String, String>> eventos = KafkaPrueba.esperar(Topics.RESERVAS_EVENTOS,
                KafkaPrueba.eventoDe(reserva.id(), "CONFIRMADA"), 1, ESPERA);
        assertThat(eventos).hasSize(1);
        assertThat(redis.hasKey("mediturno:procesado:" + confirmacionId)).isTrue();
        log.info("[kafka-control] reserva {} CONFIRMADA; evento {}", reserva.id(),
                eventos.get(0).value());
    }
}
