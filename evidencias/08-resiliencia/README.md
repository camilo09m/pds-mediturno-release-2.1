# Resiliencia ante fallas de dependencias (E3-19, E3-20)

## Herramienta

| Ítem | Valor |
|---|---|
| Inyector de fallas de red | Toxiproxy, servidor 2.5.0, imagen `ghcr.io/shopify/toxiproxy:2.5.0` |
| Cliente Java | `toxiproxy-java` 2.1.7 (versión fijada en el `pom.xml`) |
| Contenedor | Testcontainers 1.21.4, módulo `toxiproxy`, efímero (Ryuk lo elimina) |
| Doble del servicio | WireMock en el host de la prueba, detrás del proxy |
| Dependencia afectada | Validador de Previsión (el único servicio con Toxiproxy) |
| Doble sin proxy | WireMock directo, para tarificación y pacientes |
| Entorno | Artix Linux (núcleo 7.2.15-zen1), OpenJDK 64-Bit Server VM 21.0.13, Docker 29.9.3 |

### Cómo se habilita desde las pruebas

No hay nada que levantar a mano. Las clases que heredan de `BaseToxiproxy` hacen todo:

1. Inician un WireMock en un puerto dinámico del host y lo exponen a los contenedores con
   `Testcontainers.exposeHostPorts`; desde el contenedor se alcanza como
   `host.testcontainers.internal`.
2. Inician el contenedor de Toxiproxy y crean el proxy `validador`:
   escucha en `0.0.0.0:8666` y reenvía a `host.testcontainers.internal:<puerto del WireMock>`.
3. Apuntan `mediturno.clientes.validador-prevision.url` al puerto mapeado del proxy. El
   cliente es el real (`ValidadorPrevisionHttp`), con sus timeouts y la configuración de
   resiliencia de `application.yml`.
4. Antes y después de cada prueba el proxy se deja sin toxics y habilitado, y el circuito se
   reinicia. Los ayudantes `agregarLatencia`, `agregarCorteReset`, `agregarPerdidaTotal`, `agregarPerdidaParcial`, `agregarFragmentacion` y `quitarToxic` agregan y
   quitan toxics, y cada cambio escribe en el log la configuración del proxy y sus toxics en
   el JSON que informa Toxiproxy.

Configuración del proxy y toxic de latencia, tal como quedan en el log
(`toxiproxy-control.log`):

```json
{"name":"validador","listen":"[::]:8666","upstream":"host.testcontainers.internal:39691","enabled":true,"toxics":[]}
{"name":"validador","listen":"[::]:8666","upstream":"host.testcontainers.internal:39691","enabled":true,
 "toxics":[{"attributes":{"latency":3100,"jitter":0},"name":"latencia","type":"latency","stream":"downstream","toxicity":1}]}
```

El acceso al host funcionó sin alternativa en este Docker; no fue necesario usar un WireMock
en contenedor.

### Cómo ejecutar

Una clase a la vez (las pruebas miden tiempos):

```
mvn -B -pl ms-reservas verify -Dit.test=ToxiproxyControlIT -Dtest=NoExiste -Dsurefire.failIfNoSpecifiedTests=false
mvn -B -pl ms-reservas verify -Dit.test=ResilienciaClientesWireMockIT -Dtest=NoExiste -Dsurefire.failIfNoSpecifiedTests=false
mvn -B -pl ms-reservas verify -Dit.test=ResilienciaToxiproxyIT -Dtest=NoExiste -Dsurefire.failIfNoSpecifiedTests=false
mvn -B -pl ms-reservas verify -Dit.test=ResilienciaConexionIT -Dtest=NoExiste -Dsurefire.failIfNoSpecifiedTests=false
```

## Pruebas

| Clase | Qué prueba | Resultado |
|---|---|---|
| `ToxiproxyControlIT` | Control sin toxic; latencia 3100 ms sobre el timeout de 3000 ms; quitar el toxic | 3/3, dos corridas |
| `ResilienciaClientesWireMockIT` | Circuit breaker, fallback, recuperación, 404, timeout y reintento de los tres clientes, con WireMock; incluye la verificación de una llamada = un registro en el circuito = una petición | 42 ejecutadas: 40 pasan, 2 deshabilitadas por DEF-19 |
| `ResilienciaToxiproxyIT` | Latencia, corte de conexión, pérdida total, pérdida parcial, fragmentación y proxy caído sobre el Validador; apertura y recuperación del circuito | 9/9, dos corridas |
| `ResilienciaConexionIT` | Timeout de conexión de 1000 ms de los tres clientes, contra un servidor con la cola de conexiones llena (sin Docker) | 3/3, dos corridas |

Complementa a `ValidadorPrevisionWireMockIT` (carpeta `06-wiremock`), que cubre los ocho
modos de falla del Validador y sus pruebas de reintento (DEF-16).

## Inventario de mecanismos

Valores configurados, de `ms-reservas/src/main/resources/application.yml`. Veredicto:
Cumple si lo observado coincide con lo configurado; No cumple si no (defecto);
Parcial si coincide solo bajo condiciones del entorno.

| Mecanismo | Cliente | Valor configurado | Prueba que lo verifica | Observado | Veredicto |
|---|---|---|---|---|---|
| Timeout de conexión | Los tres | 1000 ms | `ResilienciaConexionIT` | Con la cola de conexiones del servidor llena, el cliente no conecta y degrada (Validador: no verificado; tarificación y pacientes: `ServicioNoDisponibleException` con su servicio) a los 1038 y 1032 ms (Validador), 1057 y 1040 ms (tarificación), 1003 y 1002 ms (pacientes). Solo válido en Linux con `tcp_abort_on_overflow=0`; sin una prueba que fije el reintento ante este error (DEF-16, DEF-19) | Parcial |
| Timeout de lectura | Validador | 3000 ms | `ValidadorPrevisionWireMockIT` modos 5 y 6; `ToxiproxyControlIT.latenciaSuperaElTimeout`; `ResilienciaToxiproxyIT.latenciaDegrada` | 2900 ms responde; 3100 ms corta a los 3,0 s y degrada | Cumple |
| Timeout de lectura | Tarificación y pacientes | 2000 ms | `ResilienciaClientesWireMockIT.timeoutDeLectura` | 1900 ms responde (1,91 s); 2100 ms corta a los 2,0 s y activa el fallback | Cumple |
| Circuit breaker: mínimo de llamadas | Los tres | 10 | `umbralDeApertura` | 9 fallas seguidas: cerrado; la 10.ª: abierto | Cumple |
| Circuit breaker: umbral | Tarificación y pacientes | 50 % | `umbralDeApertura` | 4 de 10 (40 %) y 9 de 20 (45 %): cerrado; 5 de 10 y 10 de 20 (50 %): abierto | Cumple |
| Circuit breaker: umbral | Validador | 70 % | `umbralDeApertura` | 6 de 10 (60 %), 13 de 20 (65 %): cerrado; 7 de 10 y 14 de 20 (70 %): abierto | Cumple |
| Circuit breaker: ventana | Los tres | 20 llamadas | `umbralDeApertura` (casos de 20 llamadas) | Evalúa sobre las últimas 20 | Cumple |
| Circuit breaker abierto | Los tres | Rechaza | `abiertoRechazaSinLlamar`; `ResilienciaToxiproxyIT.circuitoAbiertoRechaza` | Cinco llamadas rechazadas, cero peticiones nuevas al servicio, aunque este ya responde | Cumple |
| Espera en abierto | Tarificación y pacientes | 10 s, transición automática | `recuperacionAutomatica` | Pasa solo a semiabierto a los 10000 ms | Cumple |
| Espera en abierto | Validador | 5 s, transición automática | `recuperacionAutomatica`; `ResilienciaToxiproxyIT.recuperacionTrasQuitarElToxic` | Pasa solo a semiabierto a los 5000 ms | Cumple |
| Semiabierto | Los tres | 3 llamadas permitidas | `recuperacionAutomatica` | Con 2 exitosas sigue semiabierto; con la 3.ª cierra | Cumple |
| 404 no cuenta | Los tres | Ignorado por el circuito | `noEncontradoNoCuenta` | 20 respuestas 404: cero fallas registradas, circuito cerrado | Cumple |
| Fallback | Validador | `noVerificado` | `fallbackAnte503`; modos del Validador | Degrada, la reserva continúa | Cumple |
| Fallback | Tarificación | `ServicioNoDisponibleException` (`TAR-NO-DISPONIBLE`) | `fallbackAnte503` | Lanza la excepción con servicio `ms-tarificacion` | Cumple |
| Fallback | Pacientes | `ServicioNoDisponibleException` (`PAC-NO-DISPONIBLE`) | `fallbackAnte503` | Lanza la excepción con servicio `ms-pacientes` | Cumple |
| Reintento | Validador | 2 intentos, 200 ms | `ValidadorPrevisionWireMockIT` (3 pruebas deshabilitadas) | Una sola petición | Defecto DEF-16 |
| Reintento ante 503 | Tarificación y pacientes | 3 intentos, 200 ms, factor 2 | `reintentaAnte503` (deshabilitada) | Una sola petición en ambos | Defecto DEF-19 |
| Reintento ante error de red | Tarificación y pacientes | 3 intentos | `reintentaAnteErrorDeRed` (deshabilitada) | Tarificación: 1 petición; pacientes: 2 | Defecto DEF-19 |
| 404 no se reintenta | Tarificación y pacientes | Ignorado por el reintento | `noEncontradoNoSeReintenta` | Una petición | Cumple |
| Registro en el circuito | Los tres | Una llamada fallida = un registro | `unaLlamadaFallidaUnRegistro` | Tras 7 llamadas con 503: 7 fallidas y 7 almacenadas en el circuito, 7 peticiones al servicio, en los tres clientes | Cumple |
| Falla de red real | Validador | Degrada | `ResilienciaToxiproxyIT` | Corte (`reset_peer`) degrada; duración observada 73 y 75 ms (valor observado, la especificación no fija un tiempo); proxy caído degrada en 0,013 y 0,014 s | Cumple |
| Pérdida total de datos (toxic `timeout`) | Validador | Timeout de lectura 3000 ms, luego `noVerificado` | `perdidaTotalDegrada` | Degrada a los 3035 y 3034 ms; circuito cerrado | Cumple |
| Pérdida parcial (toxic `limit_data`, 20 bytes) | Validador | `noVerificado` | `perdidaParcialDegrada` | Respuesta truncada; degrada en 2 ms | Cumple |
| Fragmentación sin pérdida (toxic `slicer`, 10 bytes, 5 ms) | Validador | Sigue verificando | `fragmentacionNoDegrada` | Verificado en 179 y 181 ms; cero fallas en el circuito | Cumple |
| Apertura y recuperación con falla de red | Validador | 70 %, mínimo 10, 5 s, 3 llamadas | `ResilienciaToxiproxyIT` | 9 cortes: cerrado; 10: abierto; al quitar el toxic pasa a semiabierto y 3 llamadas lo cierran | Cumple |

## Observaciones

- **DEF-19.** Tarificación y pacientes tampoco reintentan: ante un 503 llega una sola petición
  al servicio en vez de tres. Las dos pruebas quedan deshabilitadas con el log de tres
  corridas idénticas (`def-19-reintento-corrida-1.log`, `-2.log`, `-3.log`; 44 pruebas, 4
  fallas por corrida). Misma manifestación que DEF-16 en el Validador.
- **Timeout de conexión (veredicto Parcial).** Se prueba con un servidor local que nunca
  acepta conexiones y tiene la cola de espera llena (tamaño 1, más dos conexiones previas):
  el núcleo de Linux descarta los SYN nuevos y el cliente espera su timeout. Toxiproxy no
  sirve, porque acepta la conexión de inmediato. Las tres llamadas degradan tras el timeout
  de 1000 ms (1002 a 1057 ms) y por debajo del máximo que permite la configuración. El
  veredicto es Parcial y no Cumple porque la prueba depende del sistema operativo: solo es
  válida en Linux con `net.ipv4.tcp_abort_on_overflow=0` (valor observado; también
  `tcp_syncookies=1` y `somaxconn=4096`). Con 1, el núcleo responde RST y el cliente falla
  de inmediato con otra excepción. Además, el Validador tarda cerca de un timeout (un solo
  intento observado), lo que coincide con que el reintento configurado no se ejecuta
  (DEF-16 y DEF-19); la prueba no cuenta intentos.
- **Pacientes ante reinicio de conexión: 2 peticiones.** La segunda no es un reintento de la
  configuración: el cliente HTTP del JDK repite por sí mismo las peticiones GET que
  encuentran la conexión reiniciada. El POST de tarificación no se repite. Se observa lo
  mismo con el Validador detrás de Toxiproxy (dos peticiones por llamada con `reset_peer`).
- **Pérdida de paquetes con Toxiproxy.** Toxiproxy es un proxy TCP: trabaja sobre el flujo de
  bytes de la conexión, y el protocolo TCP retransmite lo que se pierde en la red. No puede
  descartar paquetes IP. Se modelan sus efectos observables con toxicidad 1,0 (sin azar, para
  que las pruebas sean deterministas):
  - `timeout` con valor 0 (pérdida total): descarta los datos y mantiene la conexión abierta;
    el cliente espera hasta su timeout de lectura (3000 ms) y degrada. Observado 3035 y 3034 ms.
  - `limit_data` de 20 bytes hacia ms-reservas (pérdida parcial): la conexión se cierra tras 20
    bytes y la respuesta llega truncada; degrada.
  - `slicer` de 10 bytes con 5 ms entre trozos (fragmentación sin pérdida): todo el contenido
    llega; el Validador sigue verificando, por lo que la fragmentación no degrada.
- **Corte de conexión.** `application.yml` no fija un tiempo de falla ante un corte. Se
  registra la duración observada (73 y 75 ms) sin usarla como criterio.
- **Una llamada = un registro.** Las pruebas de umbral cuentan una llamada del cliente como un
  registro en el circuito. `unaLlamadaFallidaUnRegistro` lo verifica con 503: 7 llamadas dejan 7
  fallidas y 7 almacenadas, y el servicio recibe 7 peticiones, en los tres clientes. Con
  reinicio de conexión no se usa, por la repetición del cliente HTTP del JDK descrita arriba.
- **404 en tarificación.** El cliente de tarificación no captura el 404: el circuito lo
  ignora, pero el fallback lo convierte igual en `TAR-NO-DISPONIBLE`. `application.yml` y el
  código no indican qué debe responder ms-reservas ante un 404 de tarificación, por lo que
  no se registra como defecto.

## Supuestos y limitaciones

- El umbral del circuit breaker es inclusivo: el circuito abre cuando la tasa de fallas es igual
  o mayor al umbral, según la documentación de Resilience4j
  (https://resilience4j.readme.io/docs/circuitbreaker); `application.yml` no lo fija. El
  comportamiento observado coincide (5/10 y 10/20 abren con umbral 50 %).
- El timeout de conexión (1000 ms) se prueba solo en Linux con `tcp_abort_on_overflow=0`;
  en otros sistemas o con otro valor la prueba no es válida.

## Archivos

| Archivo | Contenido |
|---|---|
| `toxiproxy-control.log`, `toxiproxy-control-2.log` | Dos corridas de `ToxiproxyControlIT`, con la configuración del proxy y los toxics |
| `*-reporte.xml` | Reporte de failsafe de cada corrida |
| `resiliencia-clientes.log` | `ResilienciaClientesWireMockIT` con las pruebas de reintento deshabilitadas |
| `def-19-reintento-corrida-1.log`, `-2.log`, `-3.log` | Las tres corridas con las pruebas de reintento habilitadas (44 pruebas, 4 fallas idénticas) |
| `resiliencia-conexion.log`, `resiliencia-conexion-2.log` | Dos corridas de `ResilienciaConexionIT` (3 pruebas) |
| `resiliencia-toxiproxy.log`, `resiliencia-toxiproxy-2.log` | Dos corridas de `ResilienciaToxiproxyIT` (9 pruebas) |
