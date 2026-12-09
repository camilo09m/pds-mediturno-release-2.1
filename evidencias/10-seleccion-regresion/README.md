# 10 · Selección de regresión (Parte B)

Evidencia de las dos técnicas de *Regression Test Selection* aplicadas sobre la suite heredada de E2.

| Archivo | Issue | Contenido |
|---|---|---|
| `E3-24_Justificaciones_Seleccion_Manual.md` | #24 | Selección por trazabilidad manual desde *Analisis_Impacto*: 17 de 49 casos, con justificación por caso |
| `E3-25_TIA_Seleccion_Resumen.md` | #25 | Resumen de la selección por Test Impact Analysis: 46 de 49 casos |
| `E3-25_TIA_Seleccion.md` | #25 | Trazado completo caso → prueba → operaciones → código modificado, e inventario de cambios |
| `diff-ms-reservas-2.0-vs-2.1.txt` | #25 | Salida de `git diff --no-index --stat` entre el código de producción de `ms-reservas` 2.0 y el Release 2.1 (46 archivos, +1603 / −34) |

Las dos selecciones se registran en la hoja `Seleccion_Priorizacion`, en las columnas *¿Selección manual?* y *¿Selección por TIA?*. La comparación entre ambas y el conjunto final corresponden a #26.
