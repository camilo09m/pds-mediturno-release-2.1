package cl.losandes.mediturno.reservas.integracion;

import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.awaitility.Awaitility.await;

/**
 * Ayudantes para las pruebas de Kafka (E3-16): publicar mensajes JSON con clave, leer los
 * que hay en un topic filtrando por un predicado, consultar los offsets del grupo del
 * consumidor y leer la cola de mensajes muertos con sus cabeceras.
 *
 * <p>Todos los métodos abren y cierran su propio cliente, y las lecturas usan un grupo
 * aleatorio sin confirmar offsets: no interfieren con el grupo {@code ms-reservas} que
 * consume la aplicación. Nunca se afirma sobre el total de un topic (otras pruebas
 * publican en él); siempre se filtra por la clave o el identificador de la prueba.</p>
 */
final class KafkaPrueba {

    /** Grupo del consumidor de ms-reservas ({@code mediturno.kafka.grupo-consumidor}). */
    static final String GRUPO = "ms-reservas";

    private static final Duration ESPERA_DE_PUBLICACION = Duration.ofSeconds(15);

    private KafkaPrueba() {
    }

    static String servidores() {
        return BaseIntegracion.KAFKA.getBootstrapServers();
    }

    // ------------------------------------------------------------- publicar

    /** Publica un mensaje de texto con clave y espera la confirmación del broker. */
    static RecordMetadata publicar(String topic, String clave, String carga) {
        Properties p = new Properties();
        p.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, servidores());
        p.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        p.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        p.put(ProducerConfig.ACKS_CONFIG, "all");
        try (KafkaProducer<String, String> productor = new KafkaProducer<>(p)) {
            return productor.send(new ProducerRecord<>(topic, clave, carga))
                    .get(ESPERA_DE_PUBLICACION.toSeconds(), TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("No se pudo publicar en " + topic, e);
        }
    }

    /**
     * JSON de una confirmación de pago con la forma del contrato de
     * {@code mediturno.pagos.confirmaciones}. La orden de compra es {@code MT-<id de reserva>}.
     */
    static String confirmacionPago(String confirmacionId, Long idReserva, String estado) {
        return """
                {"confirmacionId":"%s","version":1,"idReserva":%d,"ordenCompra":"MT-%06d",\
                "estado":"%s","monto":2500,"ocurridoEn":"2026-12-07T10:00:00"}"""
                .formatted(confirmacionId, idReserva, idReserva, estado);
    }

    // --------------------------------------------------------------- leer

    /** Lee desde el inicio todos los registros del topic que cumplen el filtro. */
    static List<ConsumerRecord<String, String>> leer(String topic,
                                                      Predicate<ConsumerRecord<String, String>> filtro) {
        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, servidores());
        p.put(ConsumerConfig.GROUP_ID_CONFIG, "lectura-prueba-" + UUID.randomUUID());
        p.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        List<ConsumerRecord<String, String>> encontrados = new ArrayList<>();
        try (KafkaConsumer<String, String> consumidor = new KafkaConsumer<>(p)) {
            List<TopicPartition> particiones = consumidor.partitionsFor(topic).stream()
                    .map(i -> new TopicPartition(topic, i.partition())).toList();
            consumidor.assign(particiones);
            consumidor.seekToBeginning(particiones);
            Map<TopicPartition, Long> fin = consumidor.endOffsets(particiones);
            while (particiones.stream().anyMatch(tp -> consumidor.position(tp) < fin.get(tp))) {
                consumidor.poll(Duration.ofMillis(200)).forEach(r -> {
                    if (filtro.test(r)) {
                        encontrados.add(r);
                    }
                });
            }
        }
        return encontrados;
    }

    /** Espera hasta que haya al menos {@code minimo} registros que cumplan el filtro. */
    static List<ConsumerRecord<String, String>> esperar(String topic,
                                                         Predicate<ConsumerRecord<String, String>> filtro,
                                                         int minimo, Duration atMost) {
        List<ConsumerRecord<String, String>> encontrados = new ArrayList<>();
        await().atMost(atMost).pollInterval(Duration.ofMillis(300)).untilAsserted(() -> {
            encontrados.clear();
            encontrados.addAll(leer(topic, filtro));
            if (encontrados.size() < minimo) {
                throw new AssertionError("Se esperaban al menos " + minimo + " registros en "
                        + topic + " y hay " + encontrados.size());
            }
        });
        return encontrados;
    }

    /** Registros de un topic cuya clave es la indicada. */
    static Predicate<ConsumerRecord<String, String>> conClave(String clave) {
        return r -> clave.equals(r.key());
    }

    /** Eventos de reserva de un tipo dado para una reserva, en {@code mediturno.reservas.eventos}. */
    static Predicate<ConsumerRecord<String, String>> eventoDe(Long idReserva, String tipo) {
        return r -> String.valueOf(idReserva).equals(r.key())
                && r.value().contains("\"tipo\":\"" + tipo + "\"");
    }

    // ------------------------------------------------------------ offsets

    /** Offsets confirmados del grupo en el topic, por partición (0 si no hay confirmación). */
    static Map<Integer, Long> offsetsConfirmados(String grupo, String topic) {
        try (AdminClient admin = admin()) {
            Map<TopicPartition, OffsetAndMetadata> todos = admin.listConsumerGroupOffsets(grupo)
                    .partitionsToOffsetAndMetadata().get(15, TimeUnit.SECONDS);
            Map<Integer, Long> resultado = ceros(topic);
            todos.forEach((tp, om) -> {
                if (tp.topic().equals(topic)) {
                    resultado.put(tp.partition(), om.offset());
                }
            });
            return resultado;
        } catch (Exception e) {
            throw new IllegalStateException("No se pudieron leer los offsets del grupo " + grupo, e);
        }
    }

    /** Offset final (siguiente a escribir) de cada partición del topic. */
    static Map<Integer, Long> offsetsFinales(String topic) {
        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, servidores());
        p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        try (KafkaConsumer<String, String> consumidor = new KafkaConsumer<>(p)) {
            List<TopicPartition> particiones = consumidor.partitionsFor(topic).stream()
                    .map(i -> new TopicPartition(topic, i.partition())).toList();
            Map<Integer, Long> resultado = new TreeMap<>();
            consumidor.endOffsets(particiones).forEach((tp, o) -> resultado.put(tp.partition(), o));
            return resultado;
        }
    }

    /**
     * Espera a que el grupo haya terminado de procesar el mensaje publicado: su offset
     * confirmado en esa partición pasa del offset del mensaje. Con {@code ack-mode: record}
     * el consumidor confirma después de procesar el registro, o de derivarlo a la DLQ.
     */
    static void esperarConsumo(RecordMetadata mensaje, Duration atMost) {
        await().atMost(atMost).pollInterval(Duration.ofMillis(250)).untilAsserted(() -> {
            long confirmado = offsetsConfirmados(GRUPO, mensaje.topic()).get(mensaje.partition());
            if (confirmado <= mensaje.offset()) {
                throw new AssertionError("El grupo aún no procesa " + mensaje.topic() + "-"
                        + mensaje.partition() + "@" + mensaje.offset()
                        + " (confirmado=" + confirmado + ")");
            }
        });
    }

    static long suma(Map<Integer, Long> offsets) {
        return offsets.values().stream().mapToLong(Long::longValue).sum();
    }

    // ------------------------------------------------------------- topics

    static TopicDescription describir(String topic) {
        try (AdminClient admin = admin()) {
            return admin.describeTopics(List.of(topic)).allTopicNames().get(15, TimeUnit.SECONDS)
                    .get(topic);
        } catch (Exception e) {
            throw new IllegalStateException("No se pudo describir el topic " + topic, e);
        }
    }

    // ---------------------------------------------------------- cabeceras

    /** Cabeceras de un registro como texto, en orden de aparición. */
    static Map<String, String> cabeceras(ConsumerRecord<String, String> registro) {
        Map<String, String> resultado = new LinkedHashMap<>();
        for (Header h : registro.headers()) {
            resultado.put(h.key(), h.value() == null ? null
                    : new String(h.value(), StandardCharsets.UTF_8));
        }
        return resultado;
    }

    // -------------------------------------------------------------- apoyo

    private static AdminClient admin() {
        Map<String, Object> cfg = new HashMap<>();
        cfg.put(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, servidores());
        return AdminClient.create(cfg);
    }

    private static Map<Integer, Long> ceros(String topic) {
        Map<Integer, Long> m = new TreeMap<>();
        for (int i = 0; i < describir(topic).partitions().size(); i++) {
            m.put(i, 0L);
        }
        return m;
    }
}
