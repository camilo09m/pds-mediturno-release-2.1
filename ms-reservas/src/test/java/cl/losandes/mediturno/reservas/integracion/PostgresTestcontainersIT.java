package cl.losandes.mediturno.reservas.integracion;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.sql.Connection;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Prueba mínima de PostgreSQL con Testcontainers (E3-10): la aplicación está conectada a
 * la base del contenedor efímero, no a la del docker compose ni a una base en memoria.
 */
class PostgresTestcontainersIT extends BaseIntegracion {

    @Autowired DataSource dataSource;
    @Autowired JdbcTemplate jdbc;

    @Test
    @DisplayName("el contexto usa la base del contenedor efímero")
    void conexionAlContenedor() throws Exception {
        assertThat(POSTGRES.isRunning()).isTrue();
        try (Connection c = dataSource.getConnection()) {
            assertThat(c.getMetaData().getURL()).isEqualTo(POSTGRES.getJdbcUrl());
            assertThat(c.getMetaData().getDatabaseProductName()).isEqualTo("PostgreSQL");
        }
    }

    @Test
    @DisplayName("el motor es PostgreSQL 16, la versión de la imagen declarada")
    void versionDelMotor() {
        String version = jdbc.queryForObject("SHOW server_version", String.class);
        assertThat(version).startsWith("16.");
    }

    @Test
    @DisplayName("Hibernate creó el esquema en la base efímera")
    void esquemaCreado() {
        Integer tablas = jdbc.queryForObject(
                "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public'",
                Integer.class);
        assertThat(tablas).isPositive();
    }

    @Test
    @DisplayName("se registró el tiempo de arranque de los tres contenedores")
    void tiemposDeArranque() {
        assertThat(ARRANQUE_MS).containsOnlyKeys(IMAGEN_POSTGRES, IMAGEN_REDIS, IMAGEN_KAFKA);
        assertThat(ARRANQUE_MS.values()).allMatch(ms -> ms > 0);
    }
}
