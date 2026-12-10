# E3-27 · Priorización del conjunto final de regresión

## 1. Datos de priorización

Cada caso del conjunto final (#26) tiene registrados en `Seleccion_Priorizacion`:

| Dato | Escala y fuente |
|---|---|
| **Probabilidad de falla (1-5)** | 5 = el Release 2.1 cambia lo que el caso espera · 4 = impacto indirecto o defecto abierto · 3 = pasa por los servicios HTTP nuevos · 2 = solo atraviesa infraestructura nueva · 1 = no alcanza código modificado |
| **Impacto (1-5)** | 5 = dinero (multas), integridad del cupo o seguridad · 4 = máquina de estados y reglas de bloqueo · 3 = modificaciones · 2 = contrato HTTP |
| **Puntaje de riesgo** | Probabilidad × Impacto (calculado por la planilla) |
| **Defectos históricos** | Defectos de las bitácoras de E2 y E3 asociados al caso |
| **Duración (s)** | Medida en ejecución secuencial contra el ambiente completo (`Duraciones_E2_Medicion.md`) |
| **Riesgo por segundo** | Puntaje de riesgo ÷ Duración (calculado por la planilla) |

### Ajuste de probabilidad

El TIA (#25) mostró que el Release 2.1 modifica reglas que no figuran en sus notas. Aplicando la misma escala, la probabilidad de los casos que verifican esos cambios sube a 5:

| Caso | Antes | Después | Cambio que modifica lo que el caso espera |
|---|---|---|---|
| CP-05 | 3 | 5 | N8 · Toda modificación incrementa el contador |
| CP-06 | 3 | 5 | N4 · Duplicada en el mismo día |
| CP-07 | 3 | 5 | N3 · Tope de 3 reservas activas |
| CP-08 | 4 | 5 | N5 · Bloqueo por inasistencias en 6 meses móviles |
| CP-14 | 3 | 5 | N7 · ATENDIDA es un estado final |
| CP-33 | 2 | 5 | N7 · ATENDIDA es un estado final |

## 2. Criterio de orden

Se ordena el conjunto final aplicando, en este orden:

1. **Puntaje de riesgo**, de mayor a menor.
2. **Defectos históricos**, de mayor a menor (en caso de empate en el riesgo).
3. **Riesgo por segundo**, de mayor a menor (en caso de empate en los dos anteriores): entre dos casos igual de riesgosos, primero el más rápido.
4. **ID del caso**, ascendente, solo para que el orden sea único.

**Regla adicional:** las pruebas con `@Disabled` van al final, porque no se ejecutan y no aportan detección mientras no se reactiven.

### Justificación de los pesos

- **El riesgo es el criterio principal** porque el objetivo de la priorización es detectar antes los defectos de mayor consecuencia, y el APFD (#28) mide la posición del primer caso que revela cada defecto, no el tiempo.
- **Los defectos históricos van en segundo lugar** porque un caso que ya reveló defectos ejercita zonas del código con evidencia de fragilidad.
- **La duración solo desempata.** El conjunto final completo dura 47,0 s, muy por debajo del objetivo de 10 minutos, así que el tiempo no es una restricción que justifique anteponerlo al riesgo. Un orden por riesgo por segundo habría dejado al final casos críticos y lentos, como CP-04 (multa con FONASA) y CP-08 (bloqueo por inasistencias).

## 3. Orden resultante

| Orden | Caso | Prob. | Impacto | Riesgo | Defectos | Duración (s) | Riesgo/s |
|---|---|---|---|---|---|---|---|
| 1 | CP-44 | 5 | 5 | 25 | 1 | 0,50 | 49,6 |
| 2 | CP-10 | 5 | 5 | 25 | 1 | 0,78 | 32,0 |
| 3 | CP-04 | 5 | 5 | 25 | 1 | 6,38 | 3,9 |
| 4 | CP-47 | 5 | 5 | 25 | 0 | 0,23 | 107,8 |
| 5 | CP-46 | 5 | 5 | 25 | 0 | 0,25 | 102,0 |
| 6 | CP-45 | 5 | 5 | 25 | 0 | 0,38 | 66,3 |
| 7 | CP-37 | 5 | 5 | 25 | 0 | 0,56 | 44,6 |
| 8 | CP-26 | 5 | 5 | 25 | 0 | 0,60 | 41,7 |
| 9 | CP-39 | 5 | 5 | 25 | 0 | 0,60 | 41,7 |
| 10 | CP-27 | 5 | 5 | 25 | 0 | 0,92 | 27,3 |
| 11 | CP-38 | 5 | 5 | 25 | 0 | 0,98 | 25,4 |
| 12 | CP-36 | 5 | 5 | 25 | 0 | 0,99 | 25,3 |
| 13 | CP-03 | 5 | 5 | 25 | 0 | 4,90 | 5,1 |
| 14 | CP-06 | 5 | 4 | 20 | 1 | 2,23 | 9,0 |
| 15 | CP-07 | 5 | 4 | 20 | 1 | 2,52 | 7,9 |
| 16 | CP-14 | 5 | 4 | 20 | 1 | 4,54 | 4,4 |
| 17 | CP-08 | 5 | 4 | 20 | 1 | 11,59 | 1,7 |
| 18 | CP-48 | 4 | 5 | 20 | 0 | 0,23 | 87,0 |
| 19 | CP-19 | 4 | 5 | 20 | 0 | 0,65 | 30,8 |
| 20 | CP-33 | 5 | 4 | 20 | 0 | 1,10 | 18,2 |
| 21 | CP-30 | 4 | 4 | 16 | 0 | 1,56 | 10,2 |
| 22 | CP-05 | 5 | 3 | 15 | 1 | 2,42 | 6,2 |
| 23 | CP-16 | 3 | 5 | 15 | 0 | 0,58 | 25,8 |
| 24 | CP-01 | 3 | 5 | 15 | 0 | 1,50 | 10,0 |
| 25 | CP-11 | 4 | 5 | 20 | 2 | — | — |

CP-26 y CP-39 empatan en riesgo y defectos. CP-26 va primero porque su riesgo por segundo es levemente mayor (41,74 frente a 41,67).

CP-11 tiene riesgo 20 y 2 defectos históricos, así que por los criterios 1 a 3 le correspondería el puesto 14. Queda en el puesto 25 por la regla de pruebas desactivadas (`@Disabled` por DEF-12).

## 4. Reproducibilidad

El orden se obtiene ordenando la hoja `Seleccion_Priorizacion`, filtrada por *¿En conjunto final? = Sí*, con estas claves en este orden: Puntaje de riesgo (Z→A), Defectos históricos (Z→A), Riesgo por segundo (Z→A) e ID del caso (A→Z). Después se mueven al final las filas sin duración (pruebas desactivadas).
