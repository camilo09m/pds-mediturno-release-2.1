# E3-25 · Selección de regresión por TIA (resumen)

## Mecanismo

**TIA estático basado en cambios, a nivel de método.** Se compara el código de `ms-reservas` entre la versión 2.0 y el Release 2.1, y se selecciona toda prueba que, durante su ejecución (incluida la preparación de datos), alcance un método nuevo o modificado.

Se reproduce desde `PruebasSoft/` con:

```bash
git diff --no-index --stat=200 \
  pds-mediturno-reservas/src/main/java/cl/losandes/mediturno/reservas \
  pds-mediturno-release-2.1/ms-reservas/src/main/java/cl/losandes/mediturno/reservas
```

Suite analizada: pruebas API y UI heredadas de E2, rama `e3-integracion-regresion`.

## Qué cambió en el código

- **Documentado en el README:** sobrecupo, lista de espera con ventana de 15 minutos, multa del 25 %, verificación previsional, ms-pacientes, tarificación por HTTP, PostgreSQL y eventos.
- **No documentado (hallazgo):** el diff también corrige 8 reglas que coinciden con defectos de E2:
  - horario de sábado (DEF-01);
  - anticipación máxima (DEF-02);
  - tope de reservas activas (DEF-03);
  - reserva duplicada en el día (DEF-04);
  - ventana de inasistencias (DEF-05);
  - multa sobre el copago (DEF-06);
  - ATENDIDA como estado final (DEF-07);
  - contador de modificaciones (DEF-10).

La mayoría de estos cambios está en `ReservaService.crear`, que casi todas las pruebas ejecutan.

## Resultado

| | Casos | % |
|---|---|---|
| Suite E2 | 49 | 100 % |
| **Seleccionados por TIA** | **46** | **93,9 %** |
| No seleccionados | 3 | 6,1 % |

**No seleccionados** (la petición se rechaza antes de llegar a código modificado):
- **CP-20**: falta `rutPaciente`, se rechaza en la validación del controlador.
- **CP-22**: el JSON es inválido, se rechaza en la deserialización.
- **CP-24**: el nombre supera los 120 caracteres, se rechaza en la validación del controlador.

**Falso positivo declarado:** CP-21 se selecciona solo porque registra un paciente al preparar los datos. Lo que prueba (la deserialización de la reserva) no cambió.

## Limitaciones

1. Es análisis estático, no cobertura medida. Puede validarse con JaCoCo por prueba.
2. Con el perfil `efimero`, las pruebas no ejercitan los clientes HTTP ni Kafka; con el ambiente completo, sí.
3. CP-11, CP-13, CP-25, CP-41 y CP-49 están seleccionadas, pero siguen con `@Disabled`, así que no se ejecutan.
4. Solo se analizó la suite de E2. Las pruebas `*IT` y los pactos no se trazaron.

El trazado completo, caso por caso, está en `E3-25_TIA_Seleccion.md`.
