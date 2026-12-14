# 10 · Selección de regresión (Parte B)

Evidencia de las dos técnicas de *Regression Test Selection* aplicadas sobre la suite heredada de E2, de su comparación, del conjunto final adoptado, de su priorización y del APFD de los tres órdenes.

| Archivo | Issue | Contenido |
|---|---|---|
| `E3-24_Justificaciones_Seleccion_Manual.md` | #24 | Selección por trazabilidad manual desde *Analisis_Impacto*: 17 de 49 casos, con justificación por caso |
| `E3-25_TIA_Seleccion_Resumen.md` | #25 | Resumen de la selección por Test Impact Analysis: 46 de 49 casos |
| `E3-25_TIA_Seleccion.md` | #25 | Trazado completo caso → prueba → operaciones → código modificado, e inventario de cambios |
| `diff-ms-reservas-2.0-vs-2.1.txt` | #25 | Salida de `git diff --no-index --stat` entre el código de producción de `ms-reservas` 2.0 y el Release 2.1 (46 archivos, +1603 / −34) |
| `E3-26_Comparacion_Conjunto_Final.md` | #26 | Comparación manual vs. TIA, criterio y conjunto final (25 casos, reducción del 49 %) y riesgo residual |
| `Duraciones_E2_Medicion.md` | #26 | Método de medición de las duraciones, corridas realizadas y limitaciones |
| `Duraciones_E2_medidas.csv` | #26 | Duración medida por caso, con su clase, método y corrida de origen |
| `E3-27_Priorizacion.md` | #27 | Criterio de priorización y justificación de sus pesos, ajuste de probabilidad y orden final de los 25 casos |
| `E3-28_APFD.md` | #28 | Defectos sembrados en RC2 (`release-2.1-apfd`), casos que los detectan, posiciones y APFD de los órdenes original, aleatorio y priorizado, e interpretación |
| `E3-28_Deteccion_Acumulada.png` | #28 | Gráfico de detección acumulada de los tres órdenes |
| `E3-28_Resultados_RC2.csv` | #28 | Resultado por caso y corrida de la ejecución del conjunto final contra RC2 |

Los resultados se registran en la hoja `Seleccion_Priorizacion`, en las columnas *Orden*, *Prob. de falla*, *Duración (s)*, *¿Selección manual?*, *¿Selección por TIA?* y *¿En conjunto final?*, y en la hoja `APFD`.
