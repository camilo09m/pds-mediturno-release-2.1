package cl.losandes.mediturno.pacientes;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import java.time.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.*;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.junit.jupiter.Container;
import cl.losandes.mediturno.pacientes.dominio.*;
import cl.losandes.mediturno.pacientes.infraestructura.PadronService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.*;

@SpringBootTest
@Testcontainers
class PadronPostgresIT {
    @Container @ServiceConnection
    static PostgreSQLContainer<?> pg = new PostgreSQLContainer<>("postgres:16-alpine");
    @Autowired PadronService padron;
    @Autowired JdbcTemplate sql;

    @Test void altaConsultaYDuplicado() {
        var p = new Paciente("98.765.432-1","QA", LocalDate.of(1999,1,1),TipoPrevision.PARTICULAR,null,false);
        assertThat(padron.porRut(p.rut())).isEmpty();
        padron.registrar(p);
        assertThat(padron.porRut(p.rut())).contains(p);
        assertThat(padron.todos()).containsOnlyOnce(p);
        assertThatThrownBy(() -> padron.registrar(p)).isInstanceOf(ReglaNegocioException.class);
        assertThatThrownBy(() -> sql.update("insert into paciente select * from paciente where rut=?",p.rut()))
                .isInstanceOf(DuplicateKeyException.class);
        assertThatThrownBy(() -> sql.update("update paciente set nombre=null where rut=?",p.rut()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(padron.porRut(p.rut())).contains(p);
    }
}
