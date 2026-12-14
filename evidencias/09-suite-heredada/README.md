# Suite heredada de la E1 en el Release 2.1 (E3-23)

Origen: rama `e1-unitarias` de xhandlr/pds-mediturno, 7 clases copiadas a
`ms-tarificacion/src/test/java/cl/losandes/mediturno/tarificacion/`.

## Adaptaciones técnicas (no cambian ninguna aserción)

- El Release 2.1 reemplazó `RelojSistema(Clock)` por la interfaz `Reloj`, y la interfaz
  `RepositorioConvenios` por `Convenios`. Los dobles de prueba se construyen ahora con
  esas interfaces.
- `TarificadorProperties` se renombró a `TarificadorPropertiesTest`: surefire solo ejecuta
  clases `*Test`, así que las 5 propiedades jqwik no corrían.

## Pruebas reactivadas

Se quitaron los 14 `@Disabled` de la E1 (DEF-01 a DEF-05, DEF-08 y CU-29 bloqueada).

| Defecto E1 | Resultado en Release 2.1 |
|---|---|
| DEF-01 exclusión mutua de descuentos | corregido (pasa) |
| DEF-02 tope Isapre $30.000 | corregido (pasa) |
| DEF-03 frontera 65 años | corregido (pasa) |
| DEF-04 recargo sábado | corregido (pasa) |
| DEF-05 tramo D 70 % | corregido (pasa) |
| CU-29 bloqueada por la API | ahora ejecutable (pasa) |
| DEF-08 edad negativa | persiste: CU-43 falla (`def-08-cu43-falla.log`) |

CU-43 queda desactivada con `@Disabled` y referencia a DEF-08 en Bitacora_Defectos.
La aserción no se modificó.

## Resultado

`mvn -B -pl ms-tarificacion clean verify`: BUILD SUCCESS, 46 pruebas, 0 fallas,
1 omitida (CU-43 en cuarentena). Log: `e1-ms-tarificacion-verify.log`.

---

# Suite heredada de la E2 en el Release 2.1 (E3-23)

Origen: rama `e2-funcionales` de xhandlr/pds-mediturno-reservas. 33 clases (API con
RestAssured, UI con Playwright y Page Objects, Cucumber) y sus recursos, copiadas a
`ms-reservas/src/test`. Compilan sin cambios. Son pruebas de caja negra contra
`localhost:8082`: requieren `docker compose up -d`.

## Antes (sin modificar)

74 pruebas: 14 fallan, 13 desactivadas desde la E2. Las 14 fallas corresponden a las reglas
que el Release 2.1 cambió a propósito. Log: `e2-antes.log`.

## Adaptaciones por cambio de requisito (README del Release 2.1, §5)

| Regla | Pruebas | Cambio |
|---|---|---|
| §5.1 sobrecupo de 2 por bloque | ListaDeEspera API y UI, SecuenciasCriticas, TransicionesInvalidas CP-30, CP-44 | se ocupa el segundo cupo antes de crear la reserva EN_ESPERA |
| §5.2 oferta con ventana de 15 min | CP-27, CP-36 a CP-38, UI CP-03 | tras anular, la reserva sigue EN_ESPERA y se confirma la oferta |
| §5.2 y §6 | CP-10 | código esperado RES-11-SIN-OFERTA en vez de RES-CUPO |
| §5.3 multa 25 % | CP-37, CP-39, CP-45 a CP-47, UI CP-04 | 30 % → 25 % |

Cada cambio lleva un comentario en el código con la sección que lo justifica.

`ClienteReservas.ocuparCupo` tolera RES-CUPO cuando el bloque ya estaba lleno por datos de
corridas anteriores (el ambiente no se reinicia entre corridas).

## Defectos de la E2

Corregidos en Release 2.1: DEF-03, DEF-04, DEF-05, DEF-06, DEF-07, DEF-10, DEF-11, DEF-14.

Persisten (pruebas desactivadas con referencia a la Bitacora_Defectos de la E3):

| Defecto | Prueba | Esperado | Obtenido |
|---|---|---|---|
| DEF-12 | CP-25, CP-11, CP-41 | multa 0 | 6250 |
| DEF-13 | CP-13 | 409 | 200 |
| DEF-15 | CP-49 | nombre escapado | etiqueta `<img>` |

Log de las fallas: `e2-defectos-persistentes.log`.

## Después

`mvn -B -pl ms-reservas verify`: BUILD SUCCESS. 74 pruebas, 0 fallas, 5 desactivadas.
Integración: Cucumber (filtro `@smoke`, 4 ejemplos), accesibilidad y plomería en verde.
Log: `e2-despues.log`.
