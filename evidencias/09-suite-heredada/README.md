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
