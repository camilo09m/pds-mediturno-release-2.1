# E3-25 · Selección de regresión por Test Impact Analysis (TIA)

## 1. Mecanismo definido

**TIA estático basado en cambios, con granularidad de método.**

1. Se obtiene el diff del código de producción de `ms-reservas` entre la versión 2.0 y el Release 2.1.
2. Se inventarían las clases y métodos nuevos o modificados.
3. Para cada caso de prueba se trazan las operaciones del servicio que ejecuta, incluyendo la preparación de datos, porque la cobertura por prueba también las registraría.
4. **Regla de selección:** un caso se selecciona si durante su ejecución alcanza al menos un método nuevo o modificado. No se selecciona si la petición se rechaza antes de llegar al servicio, en la deserialización o en la validación del controlador, sin pasar por código modificado.

Es una selección independiente de la trazabilidad manual (#24): no usa *Analisis_Impacto* ni las notas del release, solo el código.

**Cómo reproducirlo** desde `PruebasSoft/`:

```bash
git diff --no-index --stat=200 \
  pds-mediturno-reservas/src/main/java/cl/losandes/mediturno/reservas \
  pds-mediturno-release-2.1/ms-reservas/src/main/java/cl/losandes/mediturno/reservas
```

- Versión 2.0: `pds-mediturno-reservas`. Su `src/main` no tiene cambios desde el commit base `1d47457`.
- Release 2.1: `pds-mediturno-release-2.1`, rama `main`.
- Suite trazada: rama `origin/e3-integracion-regresion`, paquetes `ms-reservas/src/test/.../api` y `.../ui` (suite heredada de E2, adaptada en #23).

Resultado del diff: **46 archivos modificados o nuevos, 1603 líneas agregadas y 34 eliminadas.**

## 2. Inventario de cambios

### 2.1 Cambios documentados en las notas del release (README §5)

| ID | Cambio | Código modificado o nuevo |
|---|---|---|
| C1 | Sobrecupo: 2 por bloque | `ReservaService.CUPOS_POR_BLOQUE` (1 → 2), `ReservaService.bloqueOcupado`, `Reserva.ocupaCupo`, `RepositorioReservas.enBloqueParaActualizar` |
| C2 | Lista de espera con ventana de 15 min | `Reserva.confirmar(ahora)`, `ofrecerCupo`, `ofertaVigente`, `expirarOferta`; `ReservaService.confirmar`, `anular` → `ofrecerCupoLiberado` (antes `promoverListaDeEspera`), `vencerOfertas`; `TareaVencerOfertas`, `RegistroOfertas*` |
| C3 | Multa RN-RES-06: 30 % → 25 % | `PoliticaAnulacion.PORCENTAJE_MULTA_MENOR` |
| C4 | Verificación previsional | `ReservaServiceOrquestado.crear` → `verificarPrevision`; `ValidadorPrevisionHttp` (perfil completo) / `ValidadorPrevisionPermisivo` (perfil `efimero`) |
| C5 | Padrón en ms-pacientes | `RepositorioPacientesHttp` (perfil completo); `ReservaServiceOrquestado.registrarPaciente` |
| C6 | Tarificación por HTTP | `TarificadorHttp` (perfil completo) |
| C7 | PostgreSQL con cerrojo pesimista | `RepositorioReservasJpa`, `ReservaJpaRepository`, `ReservaEntity` y `Mapeador` (campos nuevos `venceConfirmacionEn`, `ofertasRecibidas`) |
| C8 | Eventos y mensajería | `ReservaServiceOrquestado.emitir` en crear, confirmar, iniciar, finalizar, anular, inasistencia y modificar; `PuenteDeEventos`, `PublicadorKafka`/`PublicadorNulo`, `NotificadorPorEventos`, `ConsumidorConfirmacionesPago` |

### 2.2 Cambios **no documentados** en las notas del release (hallazgo del TIA)

El diff muestra cambios de reglas de negocio que el README no menciona. Todos coinciden con defectos registrados en la bitácora de E2:

| ID | Cambio observado en el código | Archivo | Defecto E2 relacionado |
|---|---|---|---|
| N1 | Horario de sábado restringido a 09:00–14:00 | `CalendarioAtencion.validarBloque` | DEF-01 |
| N2 | Anticipación máxima: `dias > 60` (antes `> 61`) | `ReservaService.validarAnticipacion` | DEF-02 |
| N3 | Tope de activas: `>= 3` (antes `> 3`) | `ReservaService.validarTopeDeActivas` | DEF-03 |
| N4 | Duplicada: misma especialidad y **mismo día** (antes misma hora exacta) | `ReservaService.validarDuplicadaEnElDia` | DEF-04 |
| N5 | Bloqueo por inasistencias: últimos 6 meses (antes desde el 1 de enero) | `ReservaService.validarBloqueoPorInasistencias` | DEF-05 |
| N6 | Multa calculada sobre el copago (antes sobre el arancel bruto) | `PoliticaAnulacion.calcularMulta` | DEF-06 |
| N7 | ATENDIDA pasa a ser estado final (antes podía anularse) | `MaquinaEstados` | DEF-07 |
| N8 | Toda modificación incrementa el contador (antes solo si cambiaba el día) | `Reserva.modificar` | DEF-10 |
| N9 | Ruta `/reservas` en el listado web; códigos `RES-11-*`, `PREV-NO-AFILIADO` y manejador 503 | `ReservaWebController`, `ManejadorDeErrores` | — |

Esto debe reportarse en §9 y §10.1 del informe: la trazabilidad manual no puede ver estos cambios porque no figuran en las notas del release.

## 3. Trazado caso → código modificado

Operaciones: **P** = registrar paciente · **Cr** = crear reserva · **Cf** = confirmar · **I** = iniciar · **F** = finalizar · **A** = anular · **In** = inasistencia · **M** = modificar · **G/L** = consultar o listar.

Cambios que alcanza cada operación:
- **Cr** → C1, C4, C7, C8, N1–N5
- **Cf** → C2, C7, C8
- **A** → C2, C3, C7, C8, N6
- **In** → C7, C8, N6
- **I, F** → C7, C8, N7
- **M** → C1, C7, C8, N1, N2, N8
- **P** → C5

| Caso | Prueba (rama `e3-integracion-regresion`) | Operaciones | Cambios alcanzados | TIA |
|---|---|---|---|---|
| CP-01 | `NuevaReservaUiTest#cp01_crearReservaQuedaEnBorrador` | P, Cr | C1, C4, C5, C7, C8, N1–N5 | Sí |
| CP-02 | `CicloVidaReservaUiTest#cp02_cicloCompletoTerminaEnAtendida` | P, Cr, Cf, I, F | + C2, N7 | Sí |
| CP-03 | `ListaDeEsperaUiTest#cp03_listaDeEsperaSePromueveAlAnularLaActiva` | P, Cr×2, A | + C2, C3, N6 | Sí |
| CP-04 | `MultaAnulacionUiTest#cp04_multaSegunAnticipacion` | P, Cr, Cf, A | + C2, C3, N6 | Sí |
| CP-05 | `ModificarHoraUiTest#cp05_tercerCambioDeHoraSeRechaza` | P, Cr, M×3 | + N8 | Sí |
| CP-06 | `ReservaDuplicadaUiTest#cp06_segundaReservaMismoDiaSeRechaza` | P, Cr×2 | C1, C4, C5, C7, C8, N1–N5 | Sí |
| CP-07 | `TopeReservasActivasUiTest#cp07_cuartaReservaActivaSeRechaza` | P, Cr×4 | C1, C4, C5, C7, C8, N1–N5 | Sí |
| CP-08 | `BloqueoPorInasistenciasUiTest#cp08_tresInasistenciasBloqueanReservaPorWeb` | P, (Cr, Cf, In)×3, Cr | + C2, N6 | Sí |
| CP-09 | `ModificarHoraApiTest#cp09_modificarBorradorAOtroDia` | P, Cr, M | + N8 | Sí |
| CP-10 | `ListaDeEsperaApiTest#cp10_confirmarEnEsperaSinCupo` | P, Cr×2, Cf | + C2 | Sí |
| CP-11 | `ListaDeEsperaApiTest#cp11_anularEnEsperaSinMulta` (`@Disabled`) | P, Cr×2, A | + C2, C3, N6 | Sí |
| CP-12 | `ModificarHoraApiTest#cp12_modificarConfirmadaAOtroDia` | P, Cr, Cf, M | + C2, N8 | Sí |
| CP-13 | `AnulacionEstadosApiTest#cp13_anularEnCursoSeRechaza` (`@Disabled`) | P, Cr, Cf, I, A | + C2, N7 | Sí |
| CP-14 | `AnulacionEstadosApiTest#cp14_anularAtendidaSeRechaza` | P, Cr, Cf, I, F, A | + C2, N7 | Sí |
| CP-15 | `RelojSimuladoApiTest#cp15_reservaAnteriorAlRelojSimuladoSeRechaza` | P, Cr (rechazada en el servicio) | C4, C5, N1, N2 | Sí |
| CP-16 | `EscenariosPositivosApiTest#cp16_crearYConsultarReservaValida` | P, Cr, G | C1, C4, C5, C7, C8, N1–N5 | Sí |
| CP-17 | `EscenariosPositivosApiTest#cp17_listarReservasPorPaciente` | P, Cr, L | C1, C4, C5, C7, C8, N1–N5 | Sí |
| CP-18 | `EscenariosPositivosApiTest#cp18_cicloCompletoReserva` | P, Cr, Cf, I, F | + C2, N7 | Sí |
| CP-19 | `EscenariosPositivosApiTest#cp19_anulacionMayorCuatroHorasSinMulta` | P, Cr, Cf, A | + C2, C3, N6 | Sí |
| CP-20 | `EntradasMalformadasApiTest#cp20_reservaSinRutPaciente` | Petición rechazada por `@Valid` (VAL-CAMPOS) | — | **No** |
| CP-21 | `EntradasMalformadasApiTest#cp21_fechaHoraConTipoIncorrecto` | P (preparación); la reserva se rechaza en la deserialización (VAL-JSON) | C5 | Sí (*) |
| CP-22 | `EntradasMalformadasApiTest#cp22_jsonSintacticamenteInvalido` | Petición rechazada en la deserialización (VAL-JSON) | — | **No** |
| CP-23 | `EntradasMaliciosasApiTest#cp23_intentoInyeccionNoAlteraRegistros` | P, Cr (reserva de control), G | C1, C4, C5, C7, C8, N1–N5 | Sí |
| CP-24 | `EntradasMaliciosasApiTest#cp24_nombrePacienteSobredimensionado` | Petición rechazada por `@Size(max = 120)` en `CrearPacienteRequest` (VAL-CAMPOS) | — | **No** |
| CP-25 | `AnulacionEstadosApiTest#cp25_anularBorradorSinMulta` (`@Disabled`) | P, Cr, A | + C2, C3, N6 | Sí |
| CP-26 | `ListaDeEsperaApiTest#cp26_crearEnBloqueOcupadoQuedaEnEspera` | P, Cr×2 | C1, C4, C5, C7, C8, N1–N5 | Sí |
| CP-27 | `ListaDeEsperaApiTest#cp27_anularPrimeraPromueveEnEspera` | P, Cr×2, A | + C2, C3, N6 | Sí |
| CP-28 | `InasistenciaApiTest#cp28_inasistenciaConfirmadaMulta50` | P, Cr, Cf, In | + C2, N6 | Sí |
| CP-29 | `TransicionesInvalidasApiTest#cp29_eventosInvalidosDesdeBorrador` | P, Cr, I/F/In (rechazados) | + N7 | Sí |
| CP-30 | `TransicionesInvalidasApiTest#cp30_eventosInvalidosDesdeEnEspera` | P, Cr×2, I/F/In/M (rechazados) | + N7 | Sí |
| CP-31 | `TransicionesInvalidasApiTest#cp31_eventosInvalidosDesdeConfirmada` | P, Cr, Cf, Cf/F (rechazados) | + C2, N7 | Sí |
| CP-32 | `TransicionesInvalidasApiTest#cp32_eventosInvalidosDesdeEnCurso` | P, Cr, Cf, I, eventos rechazados | + C2, N7 | Sí |
| CP-33 | `TransicionesInvalidasApiTest#cp33_eventosInvalidosDesdeAtendida` | P, Cr, Cf, I, F, eventos rechazados | + C2, N7 | Sí |
| CP-34 | `TransicionesInvalidasApiTest#cp34_eventosInvalidosDesdeAnulada` | P, Cr, Cf, A, eventos rechazados | + C2, C3, N6, N7 | Sí |
| CP-35 | `TransicionesInvalidasApiTest#cp35_eventosInvalidosDesdeNoAsistida` | P, Cr, Cf, In, eventos rechazados | + C2, N6, N7 | Sí |
| CP-36 | `SecuenciasCriticasApiTest#cp36_promoverYLuegoInasistencia` | P, Cr×2, A, In | + C2, C3, N6 | Sí |
| CP-37 | `SecuenciasCriticasApiTest#cp37_promoverYLuegoAnular` | P, Cr×2, A×2 | + C2, C3, N6 | Sí |
| CP-38 | `SecuenciasCriticasApiTest#cp38_promoverYLuegoModificar` | P, Cr×2, A, M | + C2, C3, N6, N8 | Sí |
| CP-39 | `SecuenciasCriticasApiTest#cp39_modificarConfirmadaYLuegoAnular` | P, Cr, Cf, M, A | + C2, C3, N6, N8 | Sí |
| CP-40 | `SecuenciasCriticasApiTest#cp40_modificarConfirmadaYLuegoInasistencia` | P, Cr, Cf, M, In | + C2, N6, N8 | Sí |
| CP-41 | `SecuenciasCriticasApiTest#cp41_modificarBorradorYLuegoAnular` (`@Disabled`) | P, Cr, M, A | + C2, C3, N6, N8 | Sí |
| CP-42 | `SecuenciasCriticasApiTest#cp42_dosModificacionesConfirmada` | P, Cr, Cf, M×2 | + C2, N8 | Sí |
| CP-43 | `SecuenciasCriticasApiTest#cp43_dosModificacionesBorrador` | P, Cr, M×2 | + N8 | Sí |
| CP-44 | `SecuenciasCriticasApiTest#cp44_anularEnEsperaNoPromueveOtraEnEspera` | P, Cr×3, Cf, A | + C2, C3, N6 | Sí |
| CP-45 | `ValoresLimiteAnulacionApiTest#cp45_anular240MinutosMulta30` | P, Cr, Cf, A | + C2, C3, N6 | Sí |
| CP-46 | `ValoresLimiteAnulacionApiTest#cp46_anular239MinutosMulta30` | P, Cr, Cf, A | + C2, C3, N6 | Sí |
| CP-47 | `ValoresLimiteAnulacionApiTest#cp47_anular60MinutosMulta30` | P, Cr, Cf, A | + C2, C3, N6 | Sí |
| CP-48 | `ValoresLimiteAnulacionApiTest#cp48_anular59MinutosMulta50` | P, Cr, Cf, A | + C2, C3, N6 | Sí |
| CP-49 | `XssNombrePacienteUiTest#cp49_nombreConHtmlSeMuestraEscapado` (`@Disabled`) | P, Cr, G (detalle web) | C1, C4, C5, C7, C8, N1–N5 | Sí |

"+" significa: además de lo que alcanzan P y Cr (C1, C4, C5, C7, C8, N1–N5).

(*) CP-21 se selecciona solo por la preparación de datos (registrar paciente). Su objeto de prueba, la deserialización de la reserva, no cambió. Es un falso positivo típico de la granularidad de método y conviene declararlo como tal en §10.1.

## 4. Resultado

| | Casos | % de la suite E2 |
|---|---|---|
| Suite E2 | 49 | 100 % |
| **Selección TIA** | **46** | **93,9 %** |
| No seleccionados | 3 (CP-20, CP-22, CP-24) | 6,1 % |

La reducción es pequeña porque casi todos los casos crean una reserva, y `crear` concentra la mayoría de los cambios del release (C1, C4, N1–N5) además del envoltorio nuevo `ReservaServiceOrquestado`. Con granularidad de método, el TIA casi no discrimina en esta suite. Ese es el contraste que se pide comparar con la trazabilidad manual en #26.

## 5. Limitaciones declaradas

1. **Dependencia del perfil de ejecución.** Las pruebas API y UI apuntan a un servicio ya levantado (`api.baseUrl`, por defecto `http://localhost:8082`).
   - Con el perfil `efimero`, C4, C5, C6 y C8 se resuelven con implementaciones locales (`ValidadorPrevisionPermisivo`, `RepositorioPacientesJpa`, `TarificadorLocal`, `PublicadorNulo`). Los clientes HTTP y Kafka **no se ejercitan**.
   - Con el ambiente completo (`docker compose`), sí se ejercitan, salvo `ValidadorPrevisionHttp` para pacientes PARTICULAR, que no se consultan. La mayoría de los casos de E2 usan pacientes PARTICULAR.
   - En ambos perfiles los cambios C1–C3 y N1–N8 se alcanzan igual.
2. **Es análisis estático, no cobertura medida.** "Alcanzar" un método significa ejecutarlo, no necesariamente recorrer la rama que cambió. Puede validarse después con JaCoCo por prueba.
3. **Las pruebas `@Disabled`** (CP-11, CP-13, CP-25, CP-41, CP-49) quedan seleccionadas, pero mientras sigan desactivadas no se ejecutan ni detectan regresiones.
4. **Alcance:** se analizó la suite heredada de E2. Las pruebas unitarias de E1 y las de integración y contrato de E3 (`*IT`, `*PactTest`) no se trazaron en esta selección.
