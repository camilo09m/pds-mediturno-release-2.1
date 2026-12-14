# E3-28 · APFD de los tres órdenes de regresión

## 1. Versión evaluada y defectos sembrados

Los defectos sembrados están en la rama `release-2.1-apfd` (commit `b2c7409`, "Release 2.1 - build candidato RC2"). Es la rama `main` más un solo commit que introduce 10 cambios en 6 archivos. La numeración D-01 a D-10 sigue el orden del diff.

| ID | Archivo | Cambio | Comportamiento esperado que rompe |
|---|---|---|---|
| D-01 | `ReservaService` | `DIAS_DE_BLOQUEO` 30 → 3 | Bloqueo de 30 días tras 3 inasistencias |
| D-02 | `ReservaService.validarAnticipacion` | Acepta horas hasta 1 hora en el pasado | No se reserva en el pasado |
| D-03 | `ReservaService` (lista de espera) | El cupo liberado se ofrece al **segundo** candidato (`.skip(1)`) | Se ofrece al primero de la lista |
| D-04 | `CalendarioAtencion` | Valida minutos múltiplos de 10, no del bloque | La hora debe ser inicio de bloque |
| D-05 | `PoliticaAnulacion` | `MINUTOS_SIN_COSTO` 240 → 200 | Anulación sin costo con ≥ 4 horas |
| D-06 | `Reserva` | `MAX_MODIFICACIONES` 2 → 3 | Máximo 2 modificaciones |
| D-07 | `TarificadorService` | `TOPE_ISAPRE` 30.000 → 35.000 | Tope de bonificación Isapre |
| D-08 | `TarificadorService` | `EDAD_ADULTO_MAYOR` 65 → 60 | Descuento adulto mayor desde 65 |
| D-09 | `TarificadorService` | Suma convenio y adulto mayor | Se aplica solo el mayor de los dos |
| D-10 | `TramoFonasa` | Tramo C 80 % → 85 % | Bonificación tramo C |

## 2. Ejecución y defectos detectados

- **Ambiente:** completo (`docker compose`), construido sin caché desde la rama `release-2.1-apfd`. Se comprobó que los contenedores `ms-reservas` y `ms-tarificacion` usaban las imágenes recién construidas.
- **Suite:** los 25 casos del conjunto final (#26), ejecutados secuencialmente con el perfil `sistema`. CP-11 está `@Disabled` y no se ejecuta, por lo que **n = 24**.
- **Línea base:** contra `main`, los mismos 24 casos pasan (corrida de duraciones, `Duraciones_E2_Medicion.md`). Por eso una falla nueva en RC2 se atribuye a un defecto sembrado.
- **Fallas de ambiente:** algunos casos se cortaron por `Connection reset` tras ~30 s, el mismo problema de reenvío de puertos de Docker Desktop observado en #26. Esos casos se repitieron. El detalle por corrida está en `E3-28_Resultados_RC2.csv`.

| Defecto | Casos que lo detectan | Evidencia (mensaje de la aserción) |
|---|---|---|
| D-01 | CP-08 | Tras 3 inasistencias, la reserva web no se bloquea: navega a `/reservas/{id}` en vez de quedarse en `/reservas/nueva`. Falla en 2 corridas |
| D-03 | CP-03, CP-27, CP-36, CP-37, CP-38 | Al liberarse el cupo, el primero de la lista sigue `EN_ESPERA` (`RES-11-SIN-OFERTA` al confirmar la oferta) |
| D-05 | CP-45, CP-46 | Anular con 240 y 239 minutos de anticipación: multa esperada 6250, obtenida 0. CP-46 falla en la corrida 1 y CP-45 en la 2 |
| D-06 | CP-05 | El tercer cambio de hora no muestra el error `RES-09-TOPE`: la prueba espera el mensaje hasta el tiempo límite (`BasePage.mensajeError`). Falla en 2 corridas |

**No detectados:** D-02, D-04, D-07, D-08, D-09 y D-10. Ningún caso del conjunto final reserva en el pasado ni en un minuto fuera de bloque, y la tarificación (D-07 a D-10) no se verifica con las pruebas funcionales de E2. Estos defectos son insumo para el análisis de falsos negativos (#37).

**Casos que pasan en RC2:** CP-01, 04, 06, 07, 10, 16, 19, 26, 30, 33, 39, 44, 47 y 48.

**Limitación:** CP-14 no logró un resultado limpio en RC2. En las 3 corridas falló al crear el paciente (500 en `/api/pacientes` y `Connection reset`), antes de llegar a su aserción. Ningún defecto sembrado toca la anulación de una reserva ATENDIDA, así que se considera que no detecta defectos. Sin embargo, esto no quedó comprobado con una ejecución.

## 3. Órdenes evaluados

| Pos. | Original | Aleatorio (semilla 2026) | Priorizado (#27) |
|---|---|---|---|
| 1 | CP-01 | CP-06 | CP-44 |
| 2 | **CP-03** (D-03) | CP-19 | CP-10 |
| 3 | CP-04 | **CP-08** (D-01) | CP-04 |
| 4 | **CP-05** (D-06) | CP-07 | CP-47 |
| 5 | CP-06 | CP-47 | **CP-46** (D-05) |
| 6 | CP-07 | **CP-45** (D-05) | CP-45 |
| 7 | **CP-08** (D-01) | CP-04 | **CP-37** (D-03) |
| 8 | CP-10 | **CP-03** (D-03) | CP-26 |
| 9 | CP-14 | CP-01 | CP-39 |
| 10 | CP-16 | CP-39 | CP-27 |
| 11 | CP-19 | CP-38 | CP-38 |
| 12 | CP-26 | CP-14 | CP-36 |
| 13 | CP-27 | CP-30 | CP-03 |
| 14 | CP-30 | CP-26 | CP-06 |
| 15 | CP-33 | CP-33 | CP-07 |
| 16 | CP-36 | CP-27 | CP-14 |
| 17 | CP-37 | CP-37 | **CP-08** (D-01) |
| 18 | CP-38 | CP-10 | CP-48 |
| 19 | CP-39 | CP-48 | CP-19 |
| 20 | CP-44 | CP-44 | CP-33 |
| 21 | **CP-45** (D-05) | CP-46 | CP-30 |
| 22 | CP-46 | CP-36 | **CP-05** (D-06) |
| 23 | CP-47 | CP-16 | CP-16 |
| 24 | CP-48 | **CP-05** (D-06) | CP-01 |

En negrita, el primer caso que revela cada defecto.

- **Original:** el orden natural de la suite (por ID).
- **Aleatorio:** se mezcla el orden original con `random.Random(2026).shuffle(...)` de Python y luego se quita CP-11.
- **Priorizado:** el orden de #27, sin CP-11.

## 4. Posiciones (TF) y APFD

Los defectos no detectados reciben **TF = n + 1 = 25**, como si se detectaran después del último caso. Así m se mantiene en 10, como en la hoja, y los defectos que se escapan penalizan el resultado.

| Defecto | Original | Aleatorio | Priorizado |
|---|---|---|---|
| D-01 | 7 | 3 | 17 |
| D-02 | 25 | 25 | 25 |
| D-03 | 2 | 8 | 7 |
| D-04 | 25 | 25 | 25 |
| D-05 | 21 | 6 | 5 |
| D-06 | 4 | 24 | 22 |
| D-07 | 25 | 25 | 25 |
| D-08 | 25 | 25 | 25 |
| D-09 | 25 | 25 | 25 |
| D-10 | 25 | 25 | 25 |
| **Σ TF** | **184** | **191** | **201** |
| **APFD** | **0,254** | **0,225** | **0,183** |

### Verificación manual (orden priorizado)

- Σ TF = 17 + 25 + 7 + 25 + 5 + 22 + 25 + 25 + 25 + 25 = **201**
- n · m = 24 · 10 = 240, y 201 / 240 = 0,8375
- 1 / (2n) = 1 / 48 = 0,0208
- APFD = 1 − 0,8375 + 0,0208 = **0,1833**

## 5. Gráfico de detección acumulada

![Detección acumulada](E3-28_Deteccion_Acumulada.png)

## 6. Interpretación

1. **Los tres APFD son bajos** (entre 0,18 y 0,25). La causa principal no es el orden: el conjunto final detecta solo 4 de los 10 defectos. Los 6 no detectados aportan TF = 25 en los tres órdenes, es decir, 150 de los 184 a 201 puntos de Σ TF. Ningún orden puede compensar defectos que la suite no revela.
2. **La diferencia entre órdenes la definen solo 4 defectos.** El orden priorizado es el mejor para D-05 (posición 5) y el segundo mejor para D-03 (7). Pierde por D-01 (17) y D-06 (22).
3. **El orden priorizado quedó último**, y la razón está en el criterio. Le dio el máximo riesgo (25) a la multa y la lista de espera, las áreas del release con cambios documentados. En cambio, los casos que detectan D-01 (CP-08, riesgo 20) y D-06 (CP-05, riesgo 15) quedaron en la segunda mitad. En el orden original, esos mismos casos caen al principio solo por su número de ID.
4. **Lección para el criterio:** el riesgo se estimó a partir de los cambios conocidos del release, pero los defectos sembrados están en reglas estables (bloqueo, tope de modificaciones). Un criterio que también pondere la **cantidad de reglas de negocio distintas** que cubre cada caso habría adelantado CP-05 y CP-08. Además, la diferencia entre órdenes depende de solo 4 posiciones, así que con un solo orden aleatorio no se puede afirmar que el original sea mejor en general.

## 7. Bitácora de defectos

No se registran entradas nuevas en `Bitacora_Defectos`. Las fallas observadas corresponden a los defectos sembrados a propósito, que ya son conocidos, y los `Connection reset` son fallas del ambiente local, no del sistema.

## 8. Reproducibilidad

```powershell
git worktree add --detach ..\rc2-apfd origin/release-2.1-apfd
cd ..\rc2-apfd
docker compose -p mediturno-rc2 build --no-cache ms-reservas ms-tarificacion
docker compose -p mediturno-rc2 up -d
```

Después, desde el repositorio con las pruebas de E2:

```powershell
mvn -Psistema -pl ms-reservas test "-Dtest=<24 casos del conjunto final>" "-Djunit.jupiter.execution.parallel.enabled=false" "-Dapi.baseUrl=http://127.0.0.1:8082" "-Dui.baseUrl=http://127.0.0.1:8082"
```
