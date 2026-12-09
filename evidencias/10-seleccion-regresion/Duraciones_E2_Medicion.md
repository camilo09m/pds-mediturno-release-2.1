# Medición de duraciones · suite heredada E2

## Cómo se midió

- **Fecha:** 2026-12-09.
- **Código:** rama `e3-integracion-regresion` (pruebas `ms-reservas/src/test/.../api/*ApiTest` y `.../ui/*UiTest`).
- **Ambiente:** completo del Release 2.1 (`docker compose up -d`): 5 servicios, PostgreSQL, Redis, Kafka y los dos dobles WireMock. Docker Desktop en Windows 11, con 2,84 GiB de memoria para los contenedores.
- **Comando:**

```bash
mvn -B -Psistema -pl ms-reservas test "-Dtest=**/api/*ApiTest,**/ui/*UiTest" \
    -Djunit.jupiter.execution.parallel.enabled=false
```

- **Fuente del dato:** el atributo `time` de cada `testcase` en `target/surefire-reports/TEST-*.xml`. En los casos parametrizados (CP-04, CP-29 a CP-35) la duración es la **suma** de sus invocaciones.

## Corridas

| Corrida | Modo | Resultado | Uso |
|---|---|---|---|
| 1 | Paralela (4 hilos, como en `junit-platform.properties`) | 30 errores por timeouts de ms-pacientes y ms-tarificacion bajo carga | **Descartada.** Los tiempos incluyen esperas por saturación del ambiente |
| 2 | Secuencial, contra `localhost` | 11 errores "Connection reset" tras ~30 s, sin registro en ms-reservas | Se usan los casos que pasaron sin cuelgue |
| 3 | Secuencial, contra `127.0.0.1`, solo las 6 clases afectadas | 1 error y 1 cuelgue de 30 s (CP-29 y CP-34) | Se usan los casos que pasaron sin cuelgue |

Para cada caso se tomó la **corrida secuencial más reciente en que todas sus invocaciones pasaron sin cuelgue** (sin ninguna invocación de más de 25 s). El detalle por caso, con la corrida de origen, está en `Duraciones_E2_medidas.csv`.

Los cuelgues de 30 s ocurrieron en peticiones comunes (crear paciente, crear reserva, registrar inasistencia), en puntos al azar y sin registro en `ms-reservas`. Se atribuyen al reenvío de puertos de Docker Desktop en Windows, no al sistema bajo prueba. Este comportamiento debe considerarse en el diagnóstico de flakiness (#30, #31).

## Resultados

| Conjunto | Casos con tiempo | Duración (s) |
|---|---|---|
| Suite E2 completa | 44 de 49 | 65,0 |
| Selección manual | 16 de 17 | 20,5 |
| Selección TIA | 41 de 46 | 62,7 |
| **Conjunto final** | **24 de 25** | **47,0** |

Los casos sin tiempo son los que tienen `@Disabled`: CP-11, CP-13, CP-25, CP-41 y CP-49. No se ejecutan, así que su duración no se puede medir.

## Limitaciones

1. **El tiempo por caso no incluye la preparación de cada clase.** El arranque del navegador de Playwright y la inicialización de RestAssured ocurren en `@BeforeAll` y no se asignan a ningún caso. Por eso el tiempo real de pared es mayor: la corrida secuencial completa tomó 8 min 12 s con Maven, aunque esa cifra incluye los cuelgues.
2. **El primer caso de cada clase absorbe parte del calentamiento**, por ejemplo CP-20 (2,09 s) frente a CP-22 (0,06 s).
3. **Ambiente local.** En el runner de CI los tiempos pueden ser distintos. Para verificar el objetivo de menos de 10 minutos de la regresión de PR hay que medir el conjunto final completo como una unidad (#35).
