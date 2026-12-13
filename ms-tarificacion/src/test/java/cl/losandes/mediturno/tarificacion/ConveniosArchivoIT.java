package cl.losandes.mediturno.tarificacion;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import java.time.*;
import java.nio.file.*;
import org.junit.jupiter.api.io.TempDir;

class ConveniosArchivoIT {
    @TempDir Path dir;

    @Test void descuentoYCargaUnica() throws Exception {
        Path csv = Files.writeString(dir.resolve("datos.csv"), "# prueba\n\n15.432.876-K;QA\n");
        var repo = new RepositorioConvenios(csv);
        assertThat(repo.tieneConvenioVigente("15432876k")).isTrue();
        Files.delete(csv);
        var hoy = LocalDateTime.of(2026, 12, 14, 10, 0);
        var servicio = new TarificadorService(() -> hoy, repo);
        var paciente = new Paciente("15.432.876-K", LocalDate.of(1990,1,1), TipoPrevision.PARTICULAR, null);
        var tarifa = servicio.calcular(new SolicitudTarificacion(paciente, Especialidad.values()[0], hoy.plusDays(1)));
        assertThat(tarifa.descuentoAplicado()).isEqualTo("CONVENIO_EMPRESA");
        assertThat(tarifa.montoDescuento()).isEqualTo(tarifa.arancelBruto()*15/100);
        assertThat(repo.tieneConvenioVigente("999999999")).isFalse();
    }

    @Test void fallback() {
        assertThat(new RepositorioConvenios(dir.resolve("ausente")).tieneConvenioVigente("111111111")).isTrue();
    }

    @Test void ilegible() {
        var repo = new RepositorioConvenios(dir);
        assertThatThrownBy(() -> repo.tieneConvenioVigente("QA")).isInstanceOf(java.io.UncheckedIOException.class);
    }

    @Test void observarFilaInvalida() throws Exception {
        var repo = new RepositorioConvenios(Files.writeString(dir.resolve("qa.csv"), "INVALIDO;QA\n"));
        System.out.println("CSV inválido aceptado=" + repo.tieneConvenioVigente("INVALIDO"));
        assertThat(repo.tieneConvenioVigente("111111111")).isFalse();
    }
}
