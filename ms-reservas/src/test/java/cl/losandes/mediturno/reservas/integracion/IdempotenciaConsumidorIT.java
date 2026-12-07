package cl.losandes.mediturno.reservas.integracion;

import cl.losandes.mediturno.reservas.aplicacion.ReservaService;
import cl.losandes.mediturno.reservas.aplicacion.eventos.Topics;
import cl.losandes.mediturno.reservas.dominio.EstadoReserva;
import cl.losandes.mediturno.reservas.dominio.Reserva;
import org.apache.kafka.clients.producer.RecordMetadata;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Idempotencia del consumidor de confirmaciones de pago (E3-18).
 *
 * <p>Criterio de duplicidad: dos mensajes son el mismo si tienen el mismo
 * {@code confirmacionId}. El efecto se mide de tres formas independientes: el estado
 * guardado de la reserva, la cantidad de eventos CONFIRMADA emitidos para ella en
 * {@code mediturno.reservas.eventos} y la marca {@code mediturno:procesado:<id>} en Redis.</p>
 */
class IdempotenciaConsumidorIT extends BaseIntegracion {

    private static final Logger log = LoggerFactory.getLogger(IdempotenciaConsumidorIT.class);
    private static final Duration ESPERA = Duration.ofSeconds(30);
    private static final String PREFIJO_MARCA = "mediturno:procesado:";

    @Autowired ReservaService servicio;
    @Autowired StringRedisTemplate redis;

    private final ListAppender<ILoggingEvent> registro = new ListAppender<>();
    private ch.qos.logback.classic.Logger loggerConsumidor;

    /** Captura lo que registra el consumidor, para ver cuál fue la rama que siguió. */
    @BeforeEach
    void capturarConsumidor() {
        loggerConsumidor = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(
                "cl.losandes.mediturno.reservas.infraestructura.mensajeria.ConsumidorConfirmacionesPago");
        registro.start();
        loggerConsumidor.addAppender(registro);
    }

    @AfterEach
    void soltarConsumidor() {
        loggerConsumidor.detachAppender(registro);
        registro.stop();
    }

    /** Mensajes del consumidor que mencionan el texto indicado (el log se llena desde otro hilo). */
    private List<String> mensajesCon(String texto) {
        return List.copyOf(registro.list).stream().map(ILoggingEvent::getFormattedMessage)
                .filter(m -> m.contains(texto)).toList();
    }

    private RecordMetadata publicarPago(String confirmacionId, Reserva reserva) {
        RecordMetadata m = KafkaPrueba.publicar(Topics.PAGOS_CONFIRMACIONES,
                "MT-%06d".formatted(reserva.id()),
                KafkaPrueba.confirmacionPago(confirmacionId, reserva.id(), "AUTORIZADO"));
        log.info("[idempotencia] publicado {}-{}@{} confirmacionId={} reserva={}",
                m.topic(), m.partition(), m.offset(), confirmacionId, reserva.id());
        return m;
    }

    @Test
    @DisplayName("el mismo confirmacionId publicado 3 veces produce un solo efecto")
    void mismoConfirmacionIdTresVeces() {
        Reserva reserva = ReservasDePrueba.crear(servicio);
        String confirmacionId = UUID.randomUUID().toString();

        publicarPago(confirmacionId, reserva);
        publicarPago(confirmacionId, reserva);
        RecordMetadata ultimo = publicarPago(confirmacionId, reserva);
        // Misma clave: los tres van a la misma partición y se procesan en orden.
        KafkaPrueba.esperarConsumo(ultimo, ESPERA);

        assertThat(servicio.exigir(reserva.id()).estado()).isEqualTo(EstadoReserva.CONFIRMADA);
        assertThat(redis.hasKey(PREFIJO_MARCA + confirmacionId)).isTrue();
        Long ttl = redis.getExpire(PREFIJO_MARCA + confirmacionId, TimeUnit.SECONDS);
        log.info("[idempotencia] marca {}{} presente, vigencia restante {} s", PREFIJO_MARCA,
                confirmacionId, ttl);
        // Ventana de deduplicación de 24 horas (ConsumidorConfirmacionesPago).
        assertThat(ttl).isBetween(1L, Duration.ofHours(24).toSeconds());

        // Rama seguida: las dos repeticiones se descartaron por duplicadas, no por otra razón.
        assertThat(mensajesCon(confirmacionId)).anyMatch(m -> m.contains("ya procesada"));
        assertThat(mensajesCon("ya procesada; se descarta")).filteredOn(m -> m.contains(confirmacionId))
                .hasSize(2);
        assertThat(mensajesCon("no admite confirmación")).filteredOn(m -> m.contains("MT-%06d".formatted(reserva.id())))
                .isEmpty();

        long confirmadas = ReservasDePrueba.contarConfirmadasEmitidas(servicio, reserva.id());
        log.info("[idempotencia] 3 mensajes iguales -> eventos CONFIRMADA de la reserva {} = {}",
                reserva.id(), confirmadas);
        assertThat(confirmadas).as("eventos CONFIRMADA emitidos").isEqualTo(1);
    }

    @Test
    @DisplayName("control negativo: otro confirmacionId no se descarta como duplicado")
    void otroConfirmacionIdSeProcesa() {
        Reserva a = ReservasDePrueba.crear(servicio);
        Reserva b = ReservasDePrueba.crear(servicio);
        String idA = UUID.randomUUID().toString();
        String idB = UUID.randomUUID().toString();

        // Claves distintas pueden caer en particiones distintas: se espera cada una.
        KafkaPrueba.esperarConsumo(publicarPago(idA, a), ESPERA);
        KafkaPrueba.esperarConsumo(publicarPago(idB, b), ESPERA);

        assertThat(servicio.exigir(a.id()).estado()).isEqualTo(EstadoReserva.CONFIRMADA);
        assertThat(servicio.exigir(b.id()).estado()).isEqualTo(EstadoReserva.CONFIRMADA);
        assertThat(redis.hasKey(PREFIJO_MARCA + idA)).isTrue();
        assertThat(redis.hasKey(PREFIJO_MARCA + idB)).isTrue();
        long confirmadasA = ReservasDePrueba.contarConfirmadasEmitidas(servicio, a.id());
        long confirmadasB = ReservasDePrueba.contarConfirmadasEmitidas(servicio, b.id());
        log.info("[idempotencia] control negativo: A={} CONFIRMADA, B={} CONFIRMADA",
                confirmadasA, confirmadasB);
        assertThat(confirmadasA).isEqualTo(1);
        assertThat(confirmadasB).isEqualTo(1);
    }

    @Test
    @DisplayName("el criterio es el confirmacionId, no la reserva: otro id sobre la misma reserva sí se evalúa")
    void criterioEsElConfirmacionId() {
        Reserva reserva = ReservasDePrueba.crear(servicio);
        String primero = UUID.randomUUID().toString();
        String segundo = UUID.randomUUID().toString();

        publicarPago(primero, reserva);
        RecordMetadata ultimo = publicarPago(segundo, reserva);
        KafkaPrueba.esperarConsumo(ultimo, ESPERA);

        // Ambos ids son nuevos para el registro de idempotencia: los dos dejan marca. El
        // segundo ya no puede confirmar (la reserva está CONFIRMADA), pero no se descartó
        // por duplicado: se evaluó y la máquina de estados impidió un segundo efecto.
        assertThat(redis.hasKey(PREFIJO_MARCA + primero)).isTrue();
        assertThat(redis.hasKey(PREFIJO_MARCA + segundo)).isTrue();
        assertThat(servicio.exigir(reserva.id()).estado()).isEqualTo(EstadoReserva.CONFIRMADA);
        assertThat(mensajesCon("ya procesada")).filteredOn(m -> m.contains(segundo)).isEmpty();
        assertThat(mensajesCon("no admite confirmación"))
                .filteredOn(m -> m.contains("MT-%06d".formatted(reserva.id()))).hasSize(1);
        assertThat(ReservasDePrueba.contarConfirmadasEmitidas(servicio, reserva.id())).isEqualTo(1);
    }
}
