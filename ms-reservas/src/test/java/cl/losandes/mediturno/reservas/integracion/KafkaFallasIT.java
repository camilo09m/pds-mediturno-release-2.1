package cl.losandes.mediturno.reservas.integracion;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import cl.losandes.mediturno.reservas.aplicacion.ReservaService;
import cl.losandes.mediturno.reservas.aplicacion.eventos.Topics;
import cl.losandes.mediturno.reservas.dominio.EstadoReserva;
import cl.losandes.mediturno.reservas.dominio.Reserva;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.MessageListenerContainer;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Escenarios de falla sobre Kafka (E3-17), contra el consumidor de confirmaciones de pago
 * de ms-reservas ({@code mediturno.pagos.confirmaciones}).
 *
 * <p>Valores esperados, tomados de {@code application.yml} y de {@code ConfiguracionKafka}:
 * 2 reintentos con 1000 ms entre intentos (3 intentos en total), cola de mensajes muertos
 * {@code <topic>.dlq} en la misma partición de origen, y sin reintentos para una carga
 * útil que no se puede interpretar. Cada línea de registro de un escenario lleva el prefijo
 * {@code [escenario-N]}.</p>
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class KafkaFallasIT extends BaseIntegracion {

    private static final Logger log = LoggerFactory.getLogger(KafkaFallasIT.class);
    private static final Duration ESPERA = Duration.ofSeconds(30);
    private static final String PREFIJO_MARCA = "mediturno:procesado:";
    private static final String DLQ_PAGOS = Topics.dlqDe(Topics.PAGOS_CONFIRMACIONES);
    /** Reintentos y espera de application.yml: dos reintentos de 1000 ms. */
    private static final long ESPERA_TOTAL_REINTENTOS_MS = 2 * 1000L;

    @Autowired ReservaService servicio;
    @Autowired StringRedisTemplate redis;
    @Autowired KafkaListenerEndpointRegistry registro;

    private final ListAppender<ILoggingEvent> capturaKafka = new ListAppender<>();
    private ch.qos.logback.classic.Logger loggerKafka;
    private ch.qos.logback.classic.Level nivelOriginal;

    /** Captura lo que registra el manejador de errores de Kafka (intentos y agotamiento). */
    @BeforeEach
    void capturar() {
        loggerKafka = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(
                "org.springframework.kafka.listener");
        nivelOriginal = loggerKafka.getLevel();
        loggerKafka.setLevel(ch.qos.logback.classic.Level.DEBUG);
        capturaKafka.start();
        loggerKafka.addAppender(capturaKafka);
    }

    @AfterEach
    void soltar() {
        loggerKafka.setLevel(nivelOriginal);
        loggerKafka.detachAppender(capturaKafka);
        capturaKafka.stop();
    }

    private static void esc(int n, String formato, Object... args) {
        log.info("[escenario-" + n + "] " + formato, args);
    }

    private static String clavePago(Long idReserva) {
        return "MT-%06d".formatted(idReserva);
    }

    // ---------------------------------------------------------------- 1

    @Test
    @Order(1)
    @DisplayName("escenario 1: entrega duplicada del mismo pago produce un solo efecto")
    void entregaDuplicada() {
        Reserva reserva = ReservasDePrueba.crear(servicio);
        String confirmacionId = UUID.randomUUID().toString();
        String carga = KafkaPrueba.confirmacionPago(confirmacionId, reserva.id(), "AUTORIZADO");

        esc(1, "reserva {} en estado {}; se publica 2 veces la confirmación {}",
                reserva.id(), reserva.estado(), confirmacionId);
        KafkaPrueba.publicar(Topics.PAGOS_CONFIRMACIONES, clavePago(reserva.id()), carga);
        RecordMetadata segundo = KafkaPrueba.publicar(Topics.PAGOS_CONFIRMACIONES,
                clavePago(reserva.id()), carga);
        KafkaPrueba.esperarConsumo(segundo, ESPERA);

        EstadoReserva estado = servicio.exigir(reserva.id()).estado();
        long confirmadas = ReservasDePrueba.contarConfirmadasEmitidas(servicio, reserva.id());
        boolean marca = Boolean.TRUE.equals(redis.hasKey(PREFIJO_MARCA + confirmacionId));
        esc(1, "estado={} marca en Redis={} eventos CONFIRMADA={}", estado, marca, confirmadas);

        assertThat(estado).isEqualTo(EstadoReserva.CONFIRMADA);
        assertThat(marca).isTrue();
        assertThat(confirmadas).isEqualTo(1);
        assertThat(KafkaPrueba.leer(DLQ_PAGOS, KafkaPrueba.conClave(clavePago(reserva.id()))))
                .as("el duplicado no es un error: no va a la DLQ").isEmpty();
    }

    // ---------------------------------------------------------------- 2

    @Test
    @Order(2)
    @DisplayName("escenario 2: confirmación de pago antes de que la reserva exista (webhook adelantado, RES-404) "
            + "agota 3 intentos y va a la DLQ")
    void fueraDeOrden() {
        // Fuente: el enunciado del curso indica que el webhook de Webpay "puede llegar antes que
        // la confirmación del comercio o duplicado". Un id que ninguna reserva tiene: el pago
        // llegó antes que la reserva.
        long idInexistente = 800_000_000L + Math.abs(UUID.randomUUID().getLeastSignificantBits() % 1_000_000L);
        String confirmacionId = UUID.randomUUID().toString();
        String carga = KafkaPrueba.confirmacionPago(confirmacionId, idInexistente, "AUTORIZADO");
        assertThat(servicio.porId(idInexistente)).isEmpty();

        RecordMetadata enviado = KafkaPrueba.publicar(Topics.PAGOS_CONFIRMACIONES,
                clavePago(idInexistente), carga);
        esc(2, "pago de la reserva inexistente {} publicado en {}-{}@{}",
                idInexistente, enviado.topic(), enviado.partition(), enviado.offset());

        List<ConsumerRecord<String, String>> muertos = KafkaPrueba.esperar(DLQ_PAGOS,
                KafkaPrueba.conClave(clavePago(idInexistente)), 1, Duration.ofSeconds(60));
        ConsumerRecord<String, String> dlq = muertos.get(0);
        long transcurridoMs = dlq.timestamp() - enviado.timestamp();
        Map<String, String> cabeceras = KafkaPrueba.cabeceras(dlq);
        esc(2, "llegó a {}-{}@{} tras {} ms; cabeceras={}", dlq.topic(), dlq.partition(),
                dlq.offset(), transcurridoMs, cabeceras);
        long intentos = intentosDe(confirmacionId);
        esc(2, "intentos de entrega observados en el contenedor: {}", intentos);
        assertThat(intentos).as("1 intento + 2 reintentos").isEqualTo(3);

        assertThat(muertos).as("un solo mensaje en la DLQ").hasSize(1);
        assertThat(dlq.value()).isEqualTo(carga);
        assertThat(dlq.partition()).as("misma partición de origen").isEqualTo(enviado.partition());
        // 3 intentos = 1 + 2 reintentos, con 1000 ms de espera entre ellos.
        assertThat(transcurridoMs).as("tiempo hasta la DLQ").isGreaterThanOrEqualTo(ESPERA_TOTAL_REINTENTOS_MS);
        assertThat(cabeceras.get("kafka_dlt-exception-cause-fqcn")).contains("ReglaNegocioException");
        assertThat(cabeceras.get("kafka_dlt-original-topic")).isEqualTo(Topics.PAGOS_CONFIRMACIONES);
        // La marca de idempotencia se liberó en cada intento para permitir el siguiente.
        assertThat(redis.hasKey(PREFIJO_MARCA + confirmacionId)).isFalse();
        assertThat(servicio.porId(idInexistente)).as("no se creó ninguna reserva").isEmpty();
    }

    // ---------------------------------------------------------------- 3

    @Test
    @Order(3)
    @DisplayName("escenario 3: carga útil corrupta (no JSON y JSON sin idReserva) va a la DLQ sin reintentos")
    void cargaCorrupta() {
        String tokenNoJson = UUID.randomUUID().toString();
        String tokenSinId = UUID.randomUUID().toString();
        String noJson = "esto no es json {{{ " + tokenNoJson;
        String sinIdReserva = "{\"confirmacionId\":\"" + tokenSinId
                + "\",\"version\":1,\"estado\":\"AUTORIZADO\",\"monto\":2500}";

        for (String carga : List.of(noJson, sinIdReserva)) {
            String token = carga == noJson ? tokenNoJson : tokenSinId;
            String clave = "corrupto-" + UUID.randomUUID();
            RecordMetadata enviado = KafkaPrueba.publicar(Topics.PAGOS_CONFIRMACIONES, clave, carga);
            esc(3, "carga corrupta publicada en {}-{}@{}: {}", enviado.topic(), enviado.partition(),
                    enviado.offset(), carga);

            List<ConsumerRecord<String, String>> muertos = KafkaPrueba.esperar(DLQ_PAGOS,
                    KafkaPrueba.conClave(clave), 1, ESPERA);
            ConsumerRecord<String, String> dlq = muertos.get(0);
            long transcurridoMs = dlq.timestamp() - enviado.timestamp();
            Map<String, String> cabeceras = KafkaPrueba.cabeceras(dlq);
            esc(3, "llegó a {}-{}@{} tras {} ms; cabeceras={}", dlq.topic(), dlq.partition(),
                    dlq.offset(), transcurridoMs, cabeceras);

            long intentos = intentosDe(token);
            esc(3, "intentos de entrega observados en el contenedor: {}", intentos);
            assertThat(intentos).as("sin reintentos").isEqualTo(1);
            assertThat(muertos).hasSize(1);
            assertThat(dlq.value()).as("carga útil conservada").isEqualTo(carga);
            assertThat(dlq.key()).isEqualTo(clave);
            assertThat(dlq.partition()).as("partición conservada").isEqualTo(enviado.partition());
            assertThat(cabeceras).containsKey("kafka_dlt-exception-fqcn");
            assertThat(cabeceras.get("kafka_dlt-original-topic")).isEqualTo(Topics.PAGOS_CONFIRMACIONES);
            // Con reintentos habría al menos 2000 ms de espera entre intentos.
            assertThat(transcurridoMs).as("tiempo hasta la DLQ").isLessThan(ESPERA_TOTAL_REINTENTOS_MS);
        }
    }

    // ---------------------------------------------------------------- 5

    /**
     * Observacional: ninguna RN ni el README fijan cómo debe tratarse una reversa que llega
     * antes que la autorización de la misma orden. Solo se afirma lo mecánico (ambos mensajes
     * van a la misma partición, se consumen y no hay nada en la DLQ); el estado final de la
     * reserva y los eventos se registran sin afirmarlos.
     */
    @Test
    @Order(4)
    @DisplayName("escenario 5: fuera de orden en una misma orden de compra (REVERTIDO y luego AUTORIZADO); observacional")
    void fueraDeOrdenEnMismaOrden() {
        Reserva reserva = ReservasDePrueba.crear(servicio);
        String clave = clavePago(reserva.id());
        String idReverso = UUID.randomUUID().toString();
        String idAutorizado = UUID.randomUUID().toString();
        esc(5, "reserva {} en estado {}; se publica con la misma clave {} primero REVERTIDO ({}) y luego AUTORIZADO ({})",
                reserva.id(), reserva.estado(), clave, idReverso, idAutorizado);

        RecordMetadata primero = KafkaPrueba.publicar(Topics.PAGOS_CONFIRMACIONES, clave,
                KafkaPrueba.confirmacionPago(idReverso, reserva.id(), "REVERTIDO"));
        RecordMetadata segundo = KafkaPrueba.publicar(Topics.PAGOS_CONFIRMACIONES, clave,
                KafkaPrueba.confirmacionPago(idAutorizado, reserva.id(), "AUTORIZADO"));
        esc(5, "REVERTIDO en {}-{}@{}; AUTORIZADO en {}-{}@{}", primero.topic(), primero.partition(),
                primero.offset(), segundo.topic(), segundo.partition(), segundo.offset());
        KafkaPrueba.esperarConsumo(segundo, ESPERA);

        EstadoReserva estado = servicio.exigir(reserva.id()).estado();
        boolean marcaReverso = Boolean.TRUE.equals(redis.hasKey(PREFIJO_MARCA + idReverso));
        boolean marcaAutorizado = Boolean.TRUE.equals(redis.hasKey(PREFIJO_MARCA + idAutorizado));
        int enDlq = KafkaPrueba.leer(DLQ_PAGOS, KafkaPrueba.conClave(clave)).size();
        esc(5, "observado tras consumir ambos: estado final={} marca REVERTIDO={} marca AUTORIZADO={} mensajes en la DLQ={}",
                estado, marcaReverso, marcaAutorizado, enDlq);
        long confirmadas = ReservasDePrueba.contarConfirmadasEmitidas(servicio, reserva.id());
        esc(5, "observado: eventos CONFIRMADA de la reserva={} (se anula al final solo para esperar el evento)",
                confirmadas);

        assertThat(segundo.partition()).as("misma clave, misma partición").isEqualTo(primero.partition());
        assertThat(segundo.offset()).isGreaterThan(primero.offset());
        assertThat(enDlq).as("ninguno de los dos mensajes va a la DLQ").isZero();
    }

    // ---------------------------------------------------------------- 4

    @Test
    @Order(5)
    @DisplayName("escenario 4: consumidor caído durante la publicación; al volver procesa todo una sola vez")
    void consumidorCaido() {
        int n = 4;
        List<Reserva> reservas = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            reservas.add(ReservasDePrueba.crear(servicio));
        }
        String topic = Topics.PAGOS_CONFIRMACIONES;
        List<MessageListenerContainer> contenedores = new ArrayList<>(registro.getListenerContainers());
        assertThat(contenedores).isNotEmpty();
        try {
            contenedores.forEach(MessageListenerContainer::stop);
            assertThat(contenedores).allSatisfy(c -> assertThat(c.isRunning()).isFalse());

            Map<Integer, Long> antes = KafkaPrueba.offsetsConfirmados(KafkaPrueba.GRUPO, topic);
            Map<Integer, Long> finalesAntes = KafkaPrueba.offsetsFinales(topic);
            esc(4, "consumidor detenido; offsets confirmados={} finales={}", antes, finalesAntes);

            for (Reserva r : reservas) {
                KafkaPrueba.publicar(topic, clavePago(r.id()),
                        KafkaPrueba.confirmacionPago(UUID.randomUUID().toString(), r.id(), "AUTORIZADO"));
            }
            Map<Integer, Long> finalesDespues = KafkaPrueba.offsetsFinales(topic);
            Map<Integer, Long> durante = KafkaPrueba.offsetsConfirmados(KafkaPrueba.GRUPO, topic);
            esc(4, "{} mensajes publicados con el consumidor caído; offsets confirmados={} finales={}",
                    n, durante, finalesDespues);
            assertThat(KafkaPrueba.suma(finalesDespues) - KafkaPrueba.suma(finalesAntes)).isEqualTo(n);
            assertThat(durante).as("offset confirmado sin cambios mientras está caído").isEqualTo(antes);
            for (Reserva r : reservas) {
                assertThat(servicio.exigir(r.id()).estado()).isEqualTo(EstadoReserva.BORRADOR);
            }
        } finally {
            reiniciar(contenedores);
        }

        await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(500)).untilAsserted(() ->
                assertThat(KafkaPrueba.offsetsConfirmados(KafkaPrueba.GRUPO, topic))
                        .isEqualTo(KafkaPrueba.offsetsFinales(topic)));
        esc(4, "consumidor de vuelta; offsets confirmados={} finales={}",
                KafkaPrueba.offsetsConfirmados(KafkaPrueba.GRUPO, topic), KafkaPrueba.offsetsFinales(topic));

        for (Reserva r : reservas) {
            assertThat(servicio.exigir(r.id()).estado()).isEqualTo(EstadoReserva.CONFIRMADA);
            long confirmadas = ReservasDePrueba.contarConfirmadasEmitidas(servicio, r.id());
            esc(4, "reserva {} CONFIRMADA; eventos CONFIRMADA={}", r.id(), confirmadas);
            assertThat(confirmadas).isEqualTo(1);
        }
    }

    private static void reiniciar(List<MessageListenerContainer> contenedores) {
        contenedores.stream().filter(c -> !c.isRunning()).forEach(MessageListenerContainer::start);
        esc(4, "contenedores reiniciados: {}", contenedores.stream().map(MessageListenerContainer::isRunning).toList());
    }

    /**
     * Cuántas veces entregó el contenedor el mensaje con esa confirmación al listener: el
     * contenedor registra (nivel DEBUG) una línea "Processing" por cada intento.
     */
    private long intentosDe(String confirmacionId) {
        return List.copyOf(capturaKafka.list).stream().map(ILoggingEvent::getFormattedMessage)
                .filter(m -> m.contains("Processing [GenericMessage") && m.contains(confirmacionId))
                .count();
    }
}
