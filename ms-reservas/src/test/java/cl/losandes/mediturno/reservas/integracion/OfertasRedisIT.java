package cl.losandes.mediturno.reservas.integracion;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import java.time.*;
import cl.losandes.mediturno.reservas.aplicacion.*;
import cl.losandes.mediturno.reservas.dominio.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import static org.awaitility.Awaitility.await;

class OfertasRedisIT extends BaseIntegracion {
    @Autowired ReservaService servicio;
    @Autowired RegistroOfertas ofertas;
    @Autowired StringRedisTemplate redis;

    @Test void expiracionYCierre() {
        var ahora = LocalDateTime.now();
        ofertas.abrir(-1L, ahora.plusSeconds(2), ahora);
        assertThat(ofertas.vigentes()).contains(-1L);
        await().atMost(Duration.ofSeconds(6)).until(() -> !ofertas.vigente(-1L));
        ofertas.abrir(-2L, ahora.plusMinutes(15), ahora);
        ofertas.cerrar(-2L);
        assertThat(ofertas.vigente(-2L)).isFalse();
    }

    @Test void solicitudDesdeOferta() throws Exception {
        var fecha = servicio.ahora().toLocalDate().plusDays(35).with(java.time.DayOfWeek.WEDNESDAY).atTime(12,0);
        var esp = Especialidad.values()[0];
        var primera = servicio.crear(new CrearReservaCmd("81.111.111-1", esp, fecha, Canal.WEB,false));
        servicio.crear(new CrearReservaCmd("82.222.222-2", esp, fecha, Canal.WEB,false));
        String rut="83.333.333-3";
        var id=servicio.crear(new CrearReservaCmd(rut, esp, fecha, Canal.WEB,true)).id();
        servicio.anular(primera.id());
        var mensajes=KafkaPrueba.esperar("mediturno.notificaciones.solicitudes",KafkaPrueba.conClave(rut),1,Duration.ofSeconds(25));
        var aviso=new com.fasterxml.jackson.databind.ObjectMapper().readTree(mensajes.get(0).value());
        assertThat(aviso.path("idReserva").asLong()).isEqualTo(id);
        assertThat(aviso.path("solicitudId").asText()).isNotBlank();
        assertThat(aviso.path("canal").asText()).isEqualTo("SMS");
        assertThat(aviso.path("plantilla").asText()).isEqualTo("CUPO_OFRECIDO");
        assertThat(LocalDateTime.parse(aviso.path("venceEn").asText()).withNano(0))
                .isEqualTo(servicio.exigir(id).venceConfirmacionEn().withNano(0));
    }

    @Test void confirmacionDebeCerrarVentana() {
        var fecha = servicio.ahora().toLocalDate().plusDays(35).with(java.time.DayOfWeek.WEDNESDAY).atTime(11,0);
        var esp = Especialidad.values()[0];
        var primera = servicio.crear(new CrearReservaCmd("71.111.111-1", esp, fecha, Canal.WEB,false));
        servicio.crear(new CrearReservaCmd("72.222.222-2", esp, fecha, Canal.WEB,false));
        var id = servicio.crear(new CrearReservaCmd("73.333.333-3", esp, fecha, Canal.WEB,true)).id();
        servicio.anular(primera.id());
        assertThat(servicio.exigir(id).venceConfirmacionEn()).isNotNull();
        assertThat(redis.getExpire("mediturno:oferta:"+id)).isBetween(880L,901L);
        servicio.confirmar(id);
        assertThat(servicio.exigir(id).estado()).isEqualTo(EstadoReserva.CONFIRMADA);
        System.out.println("PostgreSQL confirmada, vence="+servicio.exigir(id).venceConfirmacionEn()+" Redis TTL="+redis.getExpire("mediturno:oferta:"+id));
        assertThat(ofertas.vigente(id)).as("ventana viva tras confirmar").isFalse();
    }
}
