# Kafka: ambiente, idempotencia y escenarios de falla (E3-16, E3-17, E3-18, E3-21)

Pruebas en `ms-reservas/src/test/java/cl/losandes/mediturno/reservas/integracion/`:
`KafkaControlIT`, `IdempotenciaConsumidorIT`, `KafkaFallasIT` y `PagoSobreReservaAnuladaIT`,
con los ayudantes `KafkaPrueba` y `ReservasDePrueba`. Las cuatro clases extienden
`BaseIntegracion` (un solo contexto de Spring, con PostgreSQL, Redis y Kafka reales en
contenedores efímeros).

Comando de cada ejecución (desde la raíz del repositorio):

```
mvn -B -pl ms-reservas verify -Dit.test=<Clase> -Dtest=NoExiste -Dsurefire.failIfNoSpecifiedTests=false
```

## 1. Configuración de Kafka (E3-16)

| Parámetro | Valor | Origen |
|---|---|---|
| Imagen del broker | `confluentinc/cp-kafka:7.7.0` (Kafka 3.7, un solo broker) | `BaseIntegracion` |
| Testcontainers | 1.21.4 | `pom.xml` |
| Arranque | Una vez por JVM, en el bloque estático de `BaseIntegracion` (5,5 a 5,8 s con todos los contenedores, de los cuales Kafka toma 2,9 a 3,3 s, según los logs) | `BaseIntegracion` |
| Particiones por topic | 3 | `mediturno.kafka.particiones` |
| Réplicas | 1 | `mediturno.kafka.replicas` |
| Grupo del consumidor | `ms-reservas` | `mediturno.kafka.grupo-consumidor` |
| Modo de confirmación (ack) | `record`: se confirma el offset tras procesar cada registro | `spring.kafka.listener.ack-mode` |
| Confirmación automática | desactivada | `enable-auto-commit: false` |
| Inicio sin offset | `earliest` | `auto-offset-reset` |
| Reintentos del consumidor | 2 (3 intentos en total), 1000 ms entre intentos | `mediturno.kafka.reintentos`, `espera-entre-reintentos-ms` |
| Cola de mensajes muertos | `<topic>.dlq`, misma partición de origen | `ConfiguracionKafka` |
| Sin reintentos (directo a la DLQ) | JSON ilegible (`JsonProcessingException`) y `IllegalArgumentException` | `ConfiguracionKafka` |
| Productor | `acks=all`, `enable.idempotence=true`, `max.in.flight=5` | `spring.kafka.producer` |
| Formato del mensaje | Texto JSON plano, sin cabecera de tipo | `ConfiguracionKafka` |

### Topics

| Topic | Publica | Consume | Partición (clave) |
|---|---|---|---|
| `mediturno.reservas.eventos` | ms-reservas | ms-notificaciones | id de la reserva |
| `mediturno.reservas.eventos.dlq` | manejador de errores | revisión manual | la de origen |
| `mediturno.notificaciones.solicitudes` | ms-reservas | ms-notificaciones | RUT del paciente |
| `mediturno.notificaciones.solicitudes.dlq` | manejador de errores | revisión manual | la de origen |
| `mediturno.pagos.confirmaciones` | ms-pagos | ms-reservas | orden de compra (`MT-<id de reserva>`) |
| `mediturno.pagos.confirmaciones.dlq` | manejador de errores | revisión manual | la de origen |

Las seis colas existen con 3 particiones y 1 réplica (`control-2.log`, líneas `[kafka-control]`);
las líneas `[broker]` muestran la creación de cada partición en el log del broker.

### Evento de control

`KafkaControlIT.eventoDeControl`: se crea una reserva (BORRADOR) y se publica una
confirmación de pago AUTORIZADO válida en `mediturno.pagos.confirmaciones`. Resultado: la
reserva queda CONFIRMADA, ms-reservas emite el evento CONFIRMADA en
`mediturno.reservas.eventos` y queda la marca de idempotencia en Redis.

| Ejecución | Resultado | Registro | Reporte |
|---|---|---|---|
| 1 | 2 pruebas, 0 fallas | `control-1.log` | `control-1-reporte.xml` |
| 2 | 2 pruebas, 0 fallas | `control-2.log` | `control-2-reporte.xml` |

Dos ejecuciones separadas (contenedores nuevos cada vez) dan el mismo resultado: el ambiente
es reproducible.

## 2. Idempotencia del consumidor (E3-18)

Registro: `idempotencia.log`. Reporte: `idempotencia-reporte.xml`. 3 pruebas, 0 fallas.

### Mecanismo y criterio de duplicidad

- **Mecanismo.** El consumidor (`ConsumidorConfirmacionesPago`) registra cada
  `confirmacionId` en Redis con `SET NX EX` (`mediturno:procesado:<confirmacionId>`, vigencia
  de 24 horas). La operación es atómica: solo el primer mensaje con ese identificador
  obtiene el permiso de procesar; los demás se descartan con el registro
  "ya procesada; se descarta la repetición".
- **Criterio de duplicidad.** Dos mensajes son el mismo si tienen igual `confirmacionId`.
  No importa la reserva ni la orden de compra: dos confirmaciones distintas
  para la misma reserva no se consideran duplicadas.
- **Efecto medido.** Tres señales independientes: el estado guardado de la reserva, la cantidad
  de eventos CONFIRMADA de esa reserva en `mediturno.reservas.eventos` y la marca en Redis
  (con su vigencia). Para descartar un evento duplicado que aún viaja, la prueba anula la
  reserva al final y espera el evento ANULADA, que va a la misma partición y por lo tanto
  llega después de cualquier CONFIRMADA anterior.

| Prueba | Qué hace | Resultado |
|---|---|---|
| `mismoConfirmacionIdTresVeces` | Publica 3 veces el mismo `confirmacionId` | 1 evento CONFIRMADA, reserva CONFIRMADA, marca presente (vigencia ≤ 24 h), 2 descartes por duplicado en el registro del consumidor |
| `otroConfirmacionIdSeProcesa` | Control negativo: dos reservas, dos `confirmacionId` distintos | Ambas CONFIRMADA, 1 evento cada una, una marca por cada identificador |
| `criterioEsElConfirmacionId` | Dos `confirmacionId` distintos sobre la misma reserva | Ninguno se descarta como duplicado (ambos dejan marca); el segundo no produce otro efecto porque la reserva ya está CONFIRMADA (advertencia del consumidor) |

Conclusión: el procesamiento repetido del mismo `confirmacionId` produce un solo efecto.

## 3. Escenarios de falla (E3-17)

Registro completo: `fallas-1.log` y `fallas-2.log` (dos ejecuciones, 5 pruebas, 0 fallas cada
una) y `kafka-conjunto.log` (las cuatro clases juntas, de donde salen los extractos).
Reporte: `fallas-reporte.xml`. Las líneas llevan el prefijo `[escenario-N]`.

| Escenario | Topic | Esperado | Observado | Veredicto | Evidencia |
|---|---|---|---|---|---|
| 1. Entrega duplicada | `mediturno.pagos.confirmaciones` | El mismo pago publicado 2 veces produce 1 efecto; no va a la DLQ | Reserva CONFIRMADA, marca en Redis, 1 evento CONFIRMADA, nada en la DLQ | Cumple | `escenario-1-duplicado.log` |
| 2. Confirmación de pago antes de que la reserva exista (webhook adelantado) | `mediturno.pagos.confirmaciones` → `.dlq` | Pago de una reserva que aún no existe: `RES-404`, marca liberada, 3 intentos (1 + 2 reintentos de 1000 ms), termina en la DLQ, ninguna reserva creada | 3 intentos observados en el contenedor, llegada a la DLQ a los ~2,5 s en la misma partición, causa `ReglaNegocioException`, marca liberada, reserva inexistente | Cumple | `escenario-2-webhook-adelantado.log` |
| 3. Carga corrupta | `mediturno.pagos.confirmaciones` → `.dlq` | Texto no JSON y JSON sin `idReserva`: directo a la DLQ, sin reintentos, con la carga y la partición originales y la excepción en cabeceras | 1 solo intento en ambos casos, llegada a la DLQ a los ~0,5 s, carga y partición idénticas, cabeceras `kafka_dlt-exception-*` (`JsonParseException` e `IllegalArgumentException`) | Cumple | `escenario-3-payload-corrupto.log` |
| 4. Consumidor caído | `mediturno.pagos.confirmaciones` | Con el consumidor detenido el offset confirmado no cambia; al volver, el offset confirmado alcanza al final y cada reserva queda CONFIRMADA una sola vez | Se publicaron 4 pagos con el consumidor detenido (offset confirmado sin cambios, reservas en BORRADOR); al reiniciar, offset confirmado igual al final en las 3 particiones, 4 reservas CONFIRMADA, 1 evento CONFIRMADA cada una | Cumple | `escenario-4-consumidor-caido.log` |
| 5. Fuera de orden en una misma orden de compra | `mediturno.pagos.confirmaciones` | Sin regla (RN ni README) que fije el resultado. Solo se afirma lo mecánico: misma clave, misma partición y offsets crecientes; ambos mensajes se consumen; nada en la DLQ | Con la misma clave se publicó primero REVERTIDO y luego AUTORIZADO (`confirmacionId` distintos). Ambos consumidos, nada en la DLQ, ambas marcas en Redis. Estado final observado: CONFIRMADA, con 1 evento CONFIRMADA (solo registrado, no afirmado) | Observación (sin regla que fije el resultado esperado) | `escenario-5-misma-orden-fuera-de-orden.log` |

Fuente del escenario 2: el enunciado del curso dice que el webhook de Webpay "puede llegar
antes que la confirmación del comercio o duplicado".

Escenario 5: el consumidor solo actúa cuando el estado es AUTORIZADO (`ConfirmacionPago`);
un REVERTIDO se registra como "no autorizado" y no cambia la reserva. De punta a punta (por el
webhook de ms-pagos) la reversa y la autorización podrían compartir `codigoAutorizacion` y
quedar deduplicadas en ms-pagos (`PublicadorPagos` deduplica por `ordenCompra:codigoAutorizacion`
y traduce REVERSED y NULLIFIED a REVERTIDO). Eso no se verificó porque ms-pagos no tiene base
de pruebas de integración. La prueba publica directo en Kafka.

Notas de método:

- Los 3 intentos del escenario 2 y el intento único del escenario 3 se cuentan por las líneas
  "Processing" que el contenedor de Spring Kafka registra en nivel DEBUG para cada entrega
  (la prueba sube ese nivel solo mientras corre). El tiempo hasta la DLQ es consistente:
  más de 2000 ms con 2 esperas de 1000 ms, y menos de 2000 ms sin reintentos.
- El escenario 4 detiene los contenedores de escucha con `KafkaListenerEndpointRegistry` y los
  reinicia en un bloque `finally`. Se ejecuta al final, después del escenario 5.
- El escenario 5 es observacional: al terminar anula la reserva solo para esperar el evento
  ANULADA y así contar los CONFIRMADA emitidos; el estado final se registra antes de anular.

## 4. Pago autorizado sobre una reserva anulada (E3-21; informe, sección 8.2)

Esta evidencia corresponde a la sección 8.2 del informe y se guarda aquí porque usa el mismo
ambiente de Kafka.

Secuencia (`PagoSobreReservaAnuladaIT`, líneas `[pago-anulada]`): se crea la reserva, se anula
con el servicio, se publica un pago AUTORIZADO en `mediturno.pagos.confirmaciones` y se espera a
que el consumidor lo procese (marca en Redis y offset confirmado).

| Estado | Antes del pago | Después del pago |
|---|---|---|
| Reserva | ANULADA | ANULADA |
| Eventos CONFIRMADA | 0 | 0 |
| Mensajes en la DLQ de pagos | 0 | 0 |
| Eventos nuevos de la reserva | — | 0 |
| Solicitudes de notificación nuevas | — | 0 |
| Registro del consumidor | — | Advertencia: "Pago MT-… autorizado sobre la reserva …, que no admite confirmación (RES-10-TRANSICION). No hay reverso automático: requiere revisión manual." |

| Prueba | Resultado |
|---|---|
| `laReservaSigueAnulada` | Pasa (1 prueba, 0 fallas). Afirma solo hechos de la máquina de estados (ANULADA es terminal): la reserva sigue ANULADA, la multa no cambia y no se emite CONFIRMADA. Los demás efectos se registran en el log sin afirmarlos |

Hallazgo (inconsistencia observada, informe sección 8.2; no se registra como defecto): el
pago ya fue cobrado y la reserva sigue anulada. El sistema no ejecuta ninguna compensación
automática: no emite evento nuevo, no deja mensaje en la DLQ y no pide notificación al
paciente. Solo queda la advertencia "No hay reverso automático: requiere revisión manual" en
el registro del consumidor. El informe describe lo ocurrido y propone una compensación (solo
texto, no se implementa).

Evidencia: `pago-reserva-anulada.log` (ejecución completa; líneas `[pago-anulada]` con el
antes y el después, incluida la línea "efectos observados") y `pago-reserva-anulada-reporte.xml`.

## Archivos

| Archivo | Contenido |
|---|---|
| `control-1.log`, `control-2.log` y reportes | Ambiente y evento de control, dos ejecuciones |
| `idempotencia.log`, `idempotencia-reporte.xml` | Idempotencia |
| `fallas-1.log`, `fallas-2.log`, `fallas-reporte.xml` | Escenarios de falla, dos ejecuciones |
| `kafka-conjunto.log` | Las cuatro clases en una sola ejecución (11 pruebas, 0 fallas, 0 omitidas) |
| `escenario-1..5-*.log` | Extracto por escenario (líneas `[escenario-N]` de `kafka-conjunto.log`) |
| `pago-reserva-anulada*` | Pago sobre reserva anulada |
