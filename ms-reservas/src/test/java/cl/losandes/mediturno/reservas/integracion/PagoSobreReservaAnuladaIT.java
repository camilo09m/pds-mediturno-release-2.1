package cl.losandes.mediturno.reservas.integracion;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import cl.losandes.mediturno.reservas.aplicacion.ReservaService;
import cl.losandes.mediturno.reservas.aplicacion.eventos.Topics;
import cl.losandes.mediturno.reservas.dominio.EstadoReserva;
import cl.losandes.mediturno.reservas.dominio.Reserva;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Pago autorizado sobre una reserva ya anulada (E3-21).
 *
 * <p>Secuencia: se crea la reserva, se anula, y recién entonces llega el webhook de pago
 * (como confirmación AUTORIZADO en {@code mediturno.pagos.confirmaciones}). Se verifica el
 * estado antes y después y los efectos emitidos.</p>
 *
 * <p>Esperado (máquina de estados: ANULADA es terminal): la reserva sigue ANULADA, la multa
 * no cambia y no se emite ningún evento CONFIRMADA. Los demás efectos (eventos nuevos,
 * mensajes en la cola de mensajes muertos, solicitudes de notificación) solo se documentan
 * en el registro como hallazgo, sin afirmarlos: ninguna regla fija una compensación.</p>
 */
class PagoSobreReservaAnuladaIT extends BaseIntegracion {

    private static final Logger log = LoggerFactory.getLogger(PagoSobreReservaAnuladaIT.class);
    private static final Duration ESPERA = Duration.ofSeconds(30);
    private static final String PAGOS_DLQ = Topics.dlqDe(Topics.PAGOS_CONFIRMACIONES);

    @Autowired ReservaService servicio;
    @Autowired StringRedisTemplate redis;

    private final ListAppender<ILoggingEvent> registro = new ListAppender<>();
    private ch.qos.logback.classic.Logger loggerConsumidor;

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

    /** Resultado de reproducir el escenario: lo necesario para las dos verificaciones. */
    private record Escenario(Reserva anulada, String confirmacionId, String orden,
                             long eventosAntes, long notificacionesAntes) {
    }

    private Escenario reproducir() {
        Reserva reserva = ReservasDePrueba.crear(servicio);
        Reserva anulada = servicio.anular(reserva.id());
        log.info("[pago-anulada] reserva {} creada ({}) y anulada: estado={} multa={}",
                reserva.id(), reserva.estado(), anulada.estado(), anulada.multa());
        assertThat(servicio.exigir(reserva.id()).estado()).isEqualTo(EstadoReserva.ANULADA);

        String orden = "MT-%06d".formatted(reserva.id());
        KafkaPrueba.esperar(Topics.RESERVAS_EVENTOS, KafkaPrueba.eventoDe(reserva.id(), "ANULADA"),
                1, ESPERA);
        long eventosAntes = KafkaPrueba.leer(Topics.RESERVAS_EVENTOS,
                KafkaPrueba.conClave(String.valueOf(reserva.id()))).size();
        long notificacionesAntes = KafkaPrueba.leer(Topics.NOTIFICACIONES_SOLICITUDES,
                KafkaPrueba.conClave(reserva.rutPaciente())).size();
        log.info("[pago-anulada] antes del pago: eventos de la reserva={} solicitudes de notificación={} "
                        + "mensajes en la DLQ de pagos={}", eventosAntes, notificacionesAntes,
                KafkaPrueba.leer(PAGOS_DLQ, KafkaPrueba.conClave(orden)).size());

        String confirmacionId = UUID.randomUUID().toString();
        RecordMetadata enviado = KafkaPrueba.publicar(Topics.PAGOS_CONFIRMACIONES, orden,
                KafkaPrueba.confirmacionPago(confirmacionId, reserva.id(), "AUTORIZADO"));
        log.info("[pago-anulada] pago AUTORIZADO publicado en {}-{}@{} confirmacionId={}",
                enviado.topic(), enviado.partition(), enviado.offset(), confirmacionId);
        await().atMost(ESPERA).pollInterval(Duration.ofMillis(250))
                .until(() -> Boolean.TRUE.equals(redis.hasKey("mediturno:procesado:" + confirmacionId)));
        KafkaPrueba.esperarConsumo(enviado, ESPERA);
        log.info("[pago-anulada] pago procesado por el consumidor. Registro del consumidor: {}",
                registro.list.stream().map(ILoggingEvent::getFormattedMessage)
                        .filter(m -> m.contains(orden)).toList());
        return new Escenario(anulada, confirmacionId, orden, eventosAntes, notificacionesAntes);
    }

    @Test
    @DisplayName("el pago sobre una reserva anulada no la confirma ni emite evento CONFIRMADA")
    void laReservaSigueAnulada() {
        Escenario e = reproducir();

        EstadoReserva despues = servicio.exigir(e.anulada().id()).estado();
        long confirmadas = KafkaPrueba.leer(Topics.RESERVAS_EVENTOS,
                KafkaPrueba.eventoDe(e.anulada().id(), "CONFIRMADA")).size();
        log.info("[pago-anulada] después del pago: estado={} eventos CONFIRMADA={}", despues, confirmadas);

        assertThat(despues).isEqualTo(EstadoReserva.ANULADA);
        assertThat(servicio.exigir(e.anulada().id()).multa()).isEqualTo(e.anulada().multa());
        assertThat(confirmadas).isZero();

        // Solo se documentan (no se afirman): el informe, sección 8.2, pide describir qué
        // ocurre; ninguna regla fija una señal de compensación esperada.
        long eventosDespues = KafkaPrueba.leer(Topics.RESERVAS_EVENTOS,
                KafkaPrueba.conClave(String.valueOf(e.anulada().id()))).size();
        long notificacionesDespues = KafkaPrueba.leer(Topics.NOTIFICACIONES_SOLICITUDES,
                KafkaPrueba.conClave(e.anulada().rutPaciente())).size();
        long enDlq = KafkaPrueba.leer(PAGOS_DLQ, KafkaPrueba.conClave(e.orden())).size();
        log.info("[pago-anulada] efectos observados (antes -> después): estado ANULADA -> {}; multa {} -> {}; "
                        + "eventos de la reserva {} -> {}; solicitudes de notificación {} -> {}; "
                        + "mensajes en la DLQ de pagos 0 -> {}; el pago sigue cobrado, sin compensación automática",
                despues, e.anulada().multa(), servicio.exigir(e.anulada().id()).multa(),
                e.eventosAntes(), eventosDespues, e.notificacionesAntes(), notificacionesDespues, enDlq);
    }
}
