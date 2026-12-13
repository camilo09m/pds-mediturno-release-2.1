# E3-26 · Comparación de técnicas y conjunto final de regresión

## 1. Comparación de las dos selecciones

| | Casos | % de la suite | Reducción | Duración medida |
|---|---|---|---|---|
| Suite E2 completa (línea base) | 49 | 100 % | — | 65,0 s (44 casos) |
| Trazabilidad manual (#24) | 17 | 34,7 % | 65,3 % | 20,5 s (16 casos) |
| Test Impact Analysis (#25) | 46 | 93,9 % | 6,1 % | 62,7 s (41 casos) |

Duraciones medidas en ejecución secuencial contra el ambiente completo (ver `Duraciones_E2_Medicion.md`). Los casos con `@Disabled` (CP-11, 13, 25, 41 y 49) no se ejecutan y no tienen tiempo.

| Conjunto | Casos | Detalle |
|---|---|---|
| Coinciden (manual ∩ TIA) | 17 | CP-03, 04, 10, 11, 19, 26, 27, 30, 36, 37, 38, 39, 44, 45, 46, 47, 48 |
| Solo manual | 0 | — |
| Solo TIA | 29 | CP-01, 02, 05, 06, 07, 08, 09, 12, 13, 14, 15, 16, 17, 18, 21, 23, 25, 28, 29, 31, 32, 33, 34, 35, 40, 41, 42, 43, 49 |
| Ninguna | 3 | CP-20, 22, 24 |

**Lectura.** La selección manual está contenida completamente en la TIA: no elige ningún caso que la TIA descarte. La diferencia de 29 casos tiene dos causas:

1. **Cambios que no están en las notas del release.** El diff muestra 8 reglas modificadas que la trazabilidad manual no puede ver, porque parte de los requisitos documentados (ver #25, cambios N1–N8).
2. **Granularidad de método del TIA.** Casi todas las pruebas crean una reserva, y `crear` concentra muchos cambios. El TIA selecciona también pruebas cuyo objeto no cambió (por ejemplo, CP-21 o CP-17).

Ninguna de las dos técnicas sirve sola: la manual es precisa pero ciega a lo no documentado, y la TIA no se pierde nada pero casi no reduce.

## 2. Criterio del conjunto final

**Intersección más cobertura por cambio.**

1. Entran los 17 casos que eligen ambas técnicas.
2. Para cada cambio del código que esos 17 no verifican directamente, se agrega **el caso cuya aserción verifica ese cambio**. No basta con que la prueba pase por el método: tiene que comprobar el comportamiento que cambió.
3. Si ninguna prueba de E2 verifica un cambio, no se agrega nada y el cambio se declara como **riesgo residual**.

### 2.1 Cambios ya cubiertos por la intersección

| Cambio | Casos de la intersección que lo verifican |
|---|---|
| C1 Sobrecupo | CP-26, CP-10, CP-44 (capacidad del bloque y lista de espera) |
| C2 Lista de espera con ventana | CP-03, CP-10, CP-27, CP-36, CP-37, CP-38, CP-44 |
| C3 Multa RN-RES-06 al 25 % | CP-04, CP-37, CP-39, CP-45, CP-46, CP-47 |
| N6 Multa sobre el copago | CP-04: usa un paciente FONASA tramo B, cuyo copago es distinto del arancel bruto |
| C4 Verificación previsional (camino feliz) | CP-04: paciente FONASA, por lo que se consulta el validador. Los pacientes PARTICULAR no lo consultan |

### 2.2 Casos agregados

| Caso | Cambio que verifica | Por qué este caso |
|---|---|---|
| CP-07 | N3 · Tope de 3 reservas activas (`>=` en vez de `>`) | Es el único caso que crea una 4.ª reserva activa y espera `RES-03-TOPE` |
| CP-06 | N4 · Duplicada en el mismo día | Es el único caso con dos reservas de la misma especialidad el mismo día a distinta hora |
| CP-08 | N5 · Bloqueo por inasistencias en 6 meses móviles | Es el único caso que acumula 3 inasistencias y espera `RES-08-BLOQUEO` |
| CP-05 | N8 · Toda modificación cuenta, aunque sea el mismo día | Es el único caso que modifica la hora dentro del mismo día y espera `RES-09-TOPE` en el 3.er cambio |
| CP-14 | N7 · ATENDIDA es un estado final | Intenta anular una reserva ATENDIDA y espera `RES-10-TRANSICION`. Está habilitada en la rama del equipo |
| CP-33 | N7 · ATENDIDA es un estado final | Cubre los demás eventos sobre ATENDIDA (confirmar, iniciar, finalizar, inasistencia y modificar) |
| CP-16 | C5, C6, C7, C8 · Orquestación, persistencia y eventos en el camino principal | Crear y consultar por API: verifica que la reserva se persiste y se recupera igual a través de la nueva infraestructura |
| CP-01 | N9 · Capa web (`/reservas`) y camino principal desde la interfaz | Crea una reserva desde el formulario web y verifica el detalle |

### 2.3 Conjunto final

| | Casos | % de la suite | Reducción | Duración medida |
|---|---|---|---|---|
| **Conjunto final** | **25** | **51,0 %** | **49,0 %** | **47,0 s** (24 casos; CP-11 sin tiempo por `@Disabled`) |

CP-01, 03, 04, 05, 06, 07, 08, 10, 11, 14, 16, 19, 26, 27, 30, 33, 36, 37, 38, 39, 44, 45, 46, 47, 48.

## 3. Riesgo residual declarado

| Riesgo | Por qué queda abierto |
|---|---|
| **N1 · Horario de sábado (09:00–14:00)** | Ninguna prueba de E2 crea reservas en sábado fuera de ese horario. El cambio no se verifica en la regresión |
| **N2 · Anticipación máxima de 60 días** | Ninguna prueba de E2 reserva en el límite de 60 o 61 días. CP-15 verifica una fecha pasada, no la anticipación máxima |
| **C4 · Previsión no afiliada (`PREV-NO-AFILIADO`) y degradación del validador** | Ningún caso de E2 usa un RUT no afiliado. Lo cubren las pruebas de integración (`ValidadorPrevisionWireMockIT`), fuera de esta suite |
| **C5, C6, C8 en perfil `efimero`** | Si la regresión corre contra el perfil `efimero`, los clientes HTTP y Kafka se reemplazan por implementaciones locales y no se ejercitan |
| **Pruebas desactivadas** | CP-11 está en el conjunto final, pero sigue con `@Disabled` (DEF-12). Mientras no se reactive, no aporta detección |
| **Casos excluidos con historial** | CP-13 (DEF-13), CP-25 y CP-41 (DEF-12) y CP-49 (DEF-15, XSS crítico) quedan fuera del conjunto final. Ninguno verifica un cambio del release, y además están desactivados |

## 4. Ejecución como unidad

La suma de las duraciones del conjunto final (47,0 s) queda muy por debajo del objetivo de 10 minutos de la regresión de pull request. La ejecución del conjunto final como una sola capa, y la medición de su tiempo real de pared, se realiza en #35 (Implementar y medir la regresión de Pull Request).
