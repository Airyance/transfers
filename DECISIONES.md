# Registro de decisiones — DS-FS-20261209-v355
Inicio: **14:38** · Fin de la Parte 1: **16:04** · Fin: **16:52**

Horas de Colombia (UTC-5) del 2026-12-10, tomadas de los commits de ambos repositorios:

| Etapa | Repositorio | Primer commit | Último commit |
|---|---|---|---|
| Parte 1 — Servidor | `transfers` | 14:38 `20c9aaf` (repositorio inicial) | 16:04 `bcbc764` (pruebas de rendimiento) |
| Parte 2 — Cliente web | `transfers-web` | 16:13 `1625048` (repositorio inicial) | 16:37 `8981b3d` (README del cliente) |
| Parte 3 y `DECISIONES.md` | `transfers` | Commit de documentación | 16:52 (commit de documentación) |

**Sobre el tiempo.** La entrega tomó más de los 120 minutos que da el enunciado. Una parte importante del tiempo se dedicó a entender el ejercicio antes y durante la construcción: el contrato, la regla de fecha contable con corte a las 20:00, fines de semana y festivos, el extracto de 30 líneas del incidente y los volúmenes Pyme. Ese entendimiento es el que sostiene las decisiones de este documento, por ejemplo calcular el tope con un `SUM` indexado por fecha contable, aplicar al pie de la letra la regla de cuentas bloqueadas (S-04) o no reintentar automáticamente en el cliente. Lo reconozco como parte del proceso: en un próximo ejercicio de tiempo limitado, reservaría los primeros minutos a una lectura completa con un esquema de reglas y casos borde, y avanzaría la construcción en commits más pequeños desde el inicio.

> Alcance: supuestos y decisiones del servidor (Parte 1, D-xx) y del análisis (Parte 3). Las decisiones del cliente Angular (Parte 2, C-xx) están en la sección *Parte 2 — Cliente web*, al final.

## Supuestos

| # | Supuesto | Por qué lo asumí | Qué cambiaría si es falso |
|---|---|---|---|
| S-01 | Una cuenta **inexistente** (origen o destino) responde **403 ACCESO_DENEGADO**. | El contrato no define 404. Responder igual que a una cuenta ajena no revela qué identificadores existen (enumeración de cuentas). | Agregar un `case` en `GlobalErrorHandler` para `CuentaNoEncontradaException` con el código que se defina. |
| S-02 | El orden de evaluación de errores es **400 → 409 → 403 → 422**. | Formato primero; después la idempotencia, para que un reintento legítimo reciba siempre la respuesta original aunque el estado haya cambiado; después titularidad y reglas. El registro de idempotencia está ligado al cliente, así que no filtra información de otros. | Mover la búsqueda de idempotencia después del bloqueo y la validación de titularidad en `RealizarTransferenciaUseCase.ejecutar`. |
| S-03 | La idempotencia es por **(Idempotency-Key, cliente)** y los registros no expiran. | El canal genera un UUID por intención; dos clientes pueden coincidir en una clave sin afectarse. La expiración no está en el contrato. | Agregar TTL (por ejemplo 24 h) y un job de limpieza (ver `RIESGOS.md`). |
| S-04 | Una cuenta **destino BLOQUEADA sí recibe** el crédito; solo el **origen** bloqueado responde 422 `CUENTA_NO_HABILITADA`. | Se sigue al pie de la letra el documento guía: el contrato define 422 solo para "la cuenta origen está BLOQUEADA" y el glosario dice "Cuenta BLOQUEADA: no puede **debitarse**". No se agrega una regla que el negocio no pidió. | Agregar la validación del destino en `RealizarTransferenciaUseCase.validarYAplicar` y la condición `estado = 'ACTIVA'` en `CuentaR2dbcAdapter.acreditar` (ver *Si tuviera más tiempo*). |
| S-05 | El tope diario se calcula con las transferencias `COMPLETADA` de la cuenta origen **en la fecha contable de la nueva transferencia**, no en la fecha calendario. | Glosario: "Tope diario: máximo que puede salir de una cuenta en una misma fecha contable". | Cambiar el filtro de `consultarMontoAcumuladoDia`. |
| S-06 | `fechaContable` y `topeDisponible` del GET corresponden al **instante de la consulta** (UTC → America/Bogota). | Es lo que el cliente verá aplicado si transfiere en ese momento. | Si se requiere otra referencia, pasarla como parámetro. |
| S-07 | Los festivos se cargan en una tabla (`festivos`) vía Liquibase, solo para el periodo del enunciado. | La sección 4.1 da la lista y no se espera integración externa. | Cargar los festivos de cada año con un changeset nuevo o desde un servicio de calendario. |
| S-08 | La descripción se recorta (`trim`) antes de validar y guardar; los espacios internos se conservan. | Evita rechazos por espacios accidentales al inicio o al final. | Quitar el `trim` en `TransferenciaRequest.validar` y en el handler. |
| S-09 | `X-Cliente-Id` es confiable: lo agrega la pasarela después de autenticar. | Sección 4.3 y 6 (en local se simula con `CLI-0007`). | Validar un token (JWT) con Spring Security. |
| S-10 | Un monto con decimales en cero (`250000.00`) es válido; con decimales distintos de cero es 400. | "Monto no entero" se interpreta por valor, no por representación. | Rechazar cualquier escala > 0. |
| S-11 | Una ruta o método no soportado responde con el mismo formato `{codigo, mensaje}` (404 `RECURSO_NO_ENCONTRADO`, 4xx `SOLICITUD_NO_SOPORTADA`). | "Todo error responde {codigo, mensaje} sin detalles internos". | — |
| S-12 | La tabla `transferencias` de la v2 contiene solo transferencias entre cuentas propias. | Es el único flujo del corte; la extensión a terceros está en `GUIA-EXTENSION.md`. | Agregar la columna `tipo` (ver guía). |
| S-13 | El cliente web vive en un **repositorio Git aparte** del servidor. | Comodidad de despliegue: cada pieza se construye, versiona y publica por separado. Es una desviación consciente de la sección 11 ("un repositorio Git"). | Unir ambos en un monorepo (`/servidor`, `/cliente`) con un README raíz. |
| S-14 | Las tablas `festivos` e `idempotencia` son soporte técnico, no entidades de negocio nuevas. | El enunciado pide dos entidades (Cuenta y Transferencia) y no espera más. Los festivos son datos de la regla de fecha contable (sección 4.1) y la idempotencia es parte del contrato del POST. | Si se consideran entidades, los festivos podrían ir en configuración y la idempotencia en la misma tabla `transferencias` (columna con la clave), a costa de mezclar responsabilidades. |

## Decisiones

### D-01 Spring Boot 4.1.3 en lugar de Spring Boot 3
- **Tema:** stack
- **Contexto:** El enunciado pide Spring Boot 3. Al generar el proyecto, Spring Initializr ya no ofrece la línea 3.x porque su soporte OSS terminó.
- **Alternativas consideradas:**
  - **Boot 3.5.x configurado a mano en Gradle:** cumple el texto del enunciado, pero es una versión sin parches de seguridad OSS y no se puede generar desde la herramienta estándar.
  - **Boot 4.1.3 (Initializr):** soportado, con parches y Java 21; obliga a usar Jackson 3 (`tools.jackson`) y algunos paquetes nuevos (`org.springframework.boot.webflux.error`, `webtestclient`).
- **Decisión:** Spring Boot 4.1.3 con WebFlux, R2DBC y Java 21.
- **Por qué:** En un banco, desplegar sobre una versión sin soporte es un riesgo de seguridad mayor que desviarse de la versión indicada. El modelo de programación (WebFlux, R2DBC, reactivo de extremo a extremo) es el mismo que pide el enunciado.
- **Consecuencias y trade-offs:** Desviación consciente del requisito literal. Algunas guías y ejemplos de Boot 3 no aplican tal cual (paquetes y Jackson 3). Volver a 3.5 implicaría cambiar los imports de Jackson y de los autoconfiguradores de test.
- **Dónde se ve:** `gradle/libs.versions.toml`, `build.gradle`.

### D-02 Arquitectura hexagonal en un multimódulo Gradle (`domain`, `application`, `infrastructure`)
- **Tema:** arquitectura
- **Contexto:** El corte debe ser mantenible y fácil de extender por un desarrollador junior.
- **Alternativas consideradas:**
  - **Un solo módulo por capas (controller/service/repository):** más simple; nada impide que el dominio dependa de Spring.
  - **Hexagonal con paquetes en un módulo:** la separación queda en la convención, no en el compilador.
  - **Hexagonal multimódulo:** el compilador impide que `domain` dependa de Spring o R2DBC; un poco más de configuración.
- **Decisión:** Multimódulo: `domain` (Java puro), `application` (puertos y casos de uso, solo `reactor-core`) e `infrastructure` (Spring).
- **Por qué:** Las reglas críticas (fecha contable, topes, saldo) se prueban sin Spring y en milisegundos, y la frontera la hace cumplir Gradle.
- **Consecuencias y trade-offs:** Más archivos y un catálogo de versiones que mantener; a cambio, las capas son explícitas y el junior sabe dónde va cada cosa (`GUIA-EXTENSION.md`).
- **Dónde se ve:** `settings.gradle`, `*/build.gradle`, `gradle/libs.versions.toml`.

### D-03 Endpoints funcionales (`RouterFunction` + handler) en lugar de `@RestController`
- **Tema:** patrón
- **Contexto:** Solo hay dos endpoints y el contrato es fijo.
- **Alternativas consideradas:**
  - **`@RestController` anotado:** familiar; la validación y el mapeo quedan repartidos en anotaciones.
  - **Router funcional:** rutas en un solo lugar y flujo reactivo explícito.
- **Decisión:** `TransfersRouter` + `TransfersHandler`.
- **Por qué:** Las rutas del contrato se leen en un archivo y el handler controla de forma explícita headers, idempotencia y transacción.
- **Consecuencias y trade-offs:** Menos "magia" de Spring MVC (sin `@Valid` automático): la validación es explícita (D-12).
- **Dónde se ve:** `routers/TransfersRouter.java`, `web/TransfersHandler.java`.

### D-04 `DatabaseClient` con SQL nativo en lugar de repositorios Spring Data R2DBC
- **Tema:** datos
- **Contexto:** El incidente de la v1 nació de una consulta derivada (`findByCuentaOrigenId`) que traía todo el historial (L24 del extracto).
- **Alternativas consideradas:**
  - **`ReactiveCrudRepository`:** menos código; las consultas derivadas esconden el SQL real y facilitan cargar de más.
  - **`DatabaseClient` + SQL:** control total sobre `SELECT ... FOR UPDATE`, `SUM` agregado y `UPDATE` condicional.
- **Decisión:** `DatabaseClient` en adaptadores que implementan los puertos.
- **Por qué:** Las tres operaciones críticas (bloqueo de fila, débito condicional y suma indexada) necesitan SQL explícito y revisable.
- **Consecuencias y trade-offs:** Mapeo manual `Row → record`; las consultas deben revisarse si se cambia de motor (`MODE=PostgreSQL` reduce esa brecha).
- **Dónde se ve:** `adapter/*R2dbcAdapter.java`.

### D-05 H2 en memoria (modo PostgreSQL) en lugar de PostgreSQL en Docker
- **Tema:** datos / operación
- **Contexto:** La prueba permite cualquiera de las dos y debe ejecutarse con un solo comando.
- **Alternativas consideradas:**
  - **PostgreSQL en Docker:** más parecido a producción; exige Docker instalado y aumenta el tiempo de arranque de las pruebas.
  - **H2 en memoria:** cero instalación, base nueva por clase de prueba.
- **Decisión:** H2 en memoria con `MODE=PostgreSQL` y `LOCK_TIMEOUT=10000`.
- **Por qué:** Reproducibilidad total con `./gradlew test`; cada clase de integración usa su propia base (`support/H2Aislada`).
- **Consecuencias y trade-offs:** El comportamiento de bloqueos y planes de ejecución puede diferir de PostgreSQL (registrado en `RIESGOS.md`); los datos se pierden al reiniciar.
- **Dónde se ve:** `application.yaml`, `support/H2Aislada.java`.

### D-06 Liquibase en YAML para esquema, restricciones y datos semilla
- **Tema:** datos
- **Contexto:** Los datos de la sección 4.1 deben cargarse al arrancar y el esquema debe poder evolucionar.
- **Alternativas consideradas:**
  - **`schema.sql` + `data.sql`:** simple; sin versionado ni checksum.
  - **Flyway:** SQL versionado; igual de válido.
  - **Liquibase:** versionado declarativo y portable entre motores.
- **Decisión:** Liquibase con changesets numerados (001 esquema, 002 semilla, 003 `CHECK` de saldo, 004 PK de idempotencia).
- **Por qué:** Cambios incrementales sin editar lo ya aplicado; la guía de extensión se apoya en ese flujo.
- **Consecuencias y trade-offs:** Liquibase usa JDBC al arrancar (`spring-jdbc` + driver H2 JDBC); es un uso bloqueante **solo en el arranque**, fuera del camino de las solicitudes.
- **Dónde se ve:** `infrastructure/src/main/resources/changelog/`.

### D-07 Montos: `BigDecimal` en dominio, `decimal(19,2)` en BD y **enteros** en la API
- **Tema:** diseño / datos
- **Contexto:** El contrato exige montos enteros en pesos.
- **Alternativas consideradas:**
  - **`long` en todo el sistema:** simple; poco flexible si algún día hay centavos o divisas.
  - **`BigDecimal` en todo, incluida la API:** se serializa como `7850000.00` y rompe el contrato.
  - **`BigDecimal` interno y `long` en los DTOs de salida:** aritmética exacta y contrato respetado.
- **Decisión:** La tercera; la conversión usa `longValueExact()`, que falla si apareciera un decimal distinto de cero.
- **Por qué:** Exactitud en cálculos de dinero sin filtrar la representación interna al contrato.
- **Consecuencias y trade-offs:** Conversión explícita en el handler (`aPesos`).
- **Dónde se ve:** `dtos/response/*.java`, `TransfersHandler.aPesos`.

### D-08 Fecha contable como función pura del dominio y persistida en cada transferencia
- **Tema:** diseño
- **Contexto:** Regla de corte a las 20:00 (Colombia), fines de semana y festivos; servidores en UTC.
- **Alternativas consideradas:**
  - **Calcularla al consultar:** obliga a recalcular sobre el historial y repite el error de la v1 (`LocalDate.now()` en UTC).
  - **Calcularla al crear la transferencia y persistirla:** la consulta del tope filtra por una columna indexada.
- **Decisión:** `CalculadoraFechaContable.calcular(Instant, festivos)` en `domain`, usando `ZoneId.of("America/Bogota")`, y la columna `fecha_contable` en cada transferencia.
- **Por qué:** La regla es testeable en aislamiento (casos de borde parametrizados) y el tope se calcula sin conversiones de zona en SQL.
- **Consecuencias y trade-offs:** Si cambia la regla de corte, las transferencias históricas conservan la fecha contable con que se imputaron (lo que se espera contablemente).
- **Dónde se ve:** `domain/.../CalculadoraFechaContable.java`, `CalculadoraFechaContableTest`.

### D-09 Tope disponible con `SUM` indexado por fecha contable
- **Tema:** rendimiento
- **Contexto:** Causa raíz del incidente: la v1 leía 0,9–1,6 M filas por cuenta Pyme para sumar en memoria.
- **Alternativas consideradas:**
  - **Leer el historial y filtrar en memoria (v1):** descartado por el incidente.
  - **`SUM` en SQL filtrado por (cuenta, fecha contable, estado) con índice compuesto:** lee solo las filas del día y devuelve un número.
  - **Tabla de acumulados diarios actualizada en cada transferencia:** una fila por cuenta y día; más rápido aún, pero agrega estado derivado que hay que mantener consistente.
- **Decisión:** `SUM` indexado.
- **Por qué:** Cumple con holgura el objetivo (p95 del GET ≈ 100 ms con 50 concurrentes y 50.000 transferencias) sin estado derivado.
- **Consecuencias y trade-offs:** El costo crece con las transferencias **del día** (Pyme: hasta 2.200); si eso no bastara, la tabla de acumulados es la evolución natural.
- **Dónde se ve:** `TransferenciaR2dbcAdapter.consultarMontoAcumuladoDia`, índice `idx_transferencia_origen_fecha` en `001-schema-inicial.yaml`, `RendimientoIT`.

### D-10 Concurrencia: bloqueo pesimista ordenado + débito condicional + `CHECK`
- **Tema:** datos
- **Contexto:** "Dos solicitudes simultáneas sobre la misma cuenta no pueden dejarla con saldo negativo ni pasar su tope diario."
- **Alternativas consideradas:**
  - **Solo `UPDATE ... WHERE saldo >= monto`:** protege el saldo, **no** el tope (que depende de una suma de otra tabla).
  - **Bloqueo optimista con columna `version` y reintento:** bueno con poca contención; con Pyme (2.200 transferencias por cuenta y día) los conflictos y reintentos serían frecuentes.
  - **Aislamiento `SERIALIZABLE`:** correcto, pero con fallos de serialización a reintentar y comportamiento distinto entre motores.
  - **`SELECT ... FOR UPDATE` de origen y destino, ordenados por id:** serializa solo las operaciones sobre la misma cuenta.
- **Decisión:** Bloqueo pesimista de ambas cuentas **en orden de id** (evita interbloqueos en transferencias cruzadas A→B y B→A), débito condicional en SQL como segunda barrera y `CHECK (saldo_disponible >= 0)` como última.
- **Por qué:** Es la única opción que protege a la vez el saldo y el tope con la menor complejidad; la contención se limita a una cuenta.
- **Consecuencias y trade-offs:** Las transferencias de una misma cuenta se procesan en serie (medido: p95 ≈ 113–148 ms con 50 concurrentes sobre la misma cuenta). Es necesario un `LOCK_TIMEOUT` razonable.
- **Dónde se ve:** `RealizarTransferenciaUseCase.bloquearCuentasEnOrden`, `CuentaR2dbcAdapter.debitar`, `003-restricciones-integridad.yaml`, `TransfersConcurrenciaIT`.

### D-11 Transacción como puerto (`EjecutorTransaccional`) implementado con `TransactionalOperator`
- **Tema:** patrón
- **Contexto:** Débito, crédito, transferencia y registro de idempotencia se aplican juntos o ninguno. Además, la carrera de dos solicitudes con la misma clave solo se resuelve **fuera** de la transacción fallida.
- **Alternativas consideradas:**
  - **`@Transactional` en el caso de uso:** acopla `application` a Spring.
  - **`TransactionalOperator` en el handler:** funciona, pero deja la frontera transaccional y parte de la idempotencia en la capa web.
  - **Puerto `EjecutorTransaccional` en `application`, implementado en infraestructura:** el caso de uso decide qué es atómico sin conocer Spring.
- **Decisión:** El caso de uso envuelve la ejecución nueva con `ejecutorTransaccional.enTransaccion(...)`; `EjecutorTransaccionalR2dbc` lo implementa con `TransactionalOperator`.
- **Por qué:** Toda la regla (idempotencia, bloqueo, validación y escritura) queda en un solo lugar y se prueba de forma unitaria, incluida la recuperación ante clave duplicada.
- **Consecuencias y trade-offs:** Un puerto más; las pruebas unitarias usan un ejecutor de paso que cuenta las transacciones abiertas.
- **Dónde se ve:** `application/port/EjecutorTransaccional.java`, `adapter/EjecutorTransaccionalR2dbc.java`, `RealizarTransferenciaUseCase.ejecutar`, `TransfersAtomicidadIT`.

### D-12 Validación de entrada en el DTO (`TransferenciaRequest.validar()`) en lugar de Bean Validation
- **Tema:** diseño
- **Contexto:** Las reglas de 400 son pocas y deben coincidir exactamente con las del cliente (Parte 2).
- **Alternativas consideradas:**
  - **Anotaciones `@Pattern`, `@Min` y `@Max`:** declarativo; en handlers funcionales hay que invocar el validador a mano y los mensajes se arman aparte.
  - **Método `validar()` explícito:** las mismas reglas en un único lugar, fáciles de replicar en Angular.
- **Decisión:** `validar()` con mínimo 1.000, máximo 5.000.000, monto entero y descripción de 1 a 40 caracteres con `^[\p{L}\p{N} .,-]{1,40}$`.
- **Por qué:** Paridad exacta cliente-servidor y mensajes controlados.
- **Consecuencias y trade-offs:** No se usa `spring-boot-starter-validation` (no está entre las dependencias). Si las reglas crecen, Bean Validation vuelve a ser una opción.
- **Dónde se ve:** `dtos/request/TransferenciaRequest.java`, `TransferenciaRequestTest`.

### D-13 Idempotencia en el caso de uso: PK (clave, cliente), huella SHA-256 de la intención y comprobante guardado
- **Tema:** diseño / seguridad
- **Contexto:** El canal reenvía con la misma `Idempotency-Key`; una misma clave con otro contenido debe dar 409.
- **Alternativas consideradas:**
  - **Caché en memoria:** se pierde al reiniciar y no funciona con varias réplicas.
  - **Guardar la respuesta HTTP serializada desde el handler:** mezcla la regla con la capa web y duplica la lógica entre el handler y el caso de uso.
  - **Guardar en una tabla el comprobante de dominio, en la misma transacción que la transferencia:** sobrevive reinicios, es compartido entre réplicas y la respuesta repetida se reconstruye igual.
- **Decisión:**
  - Tabla `idempotencia` con PK `(idempotency_key, cliente_id)`.
  - La **huella** SHA-256 se calcula sobre la intención: origen, destino, monto por valor y descripción sin espacios exteriores.
  - Se guarda el `ComprobanteTransferencia`.
  - Si dos solicitudes con la misma clave llegan a la vez, la segunda choca con la PK (`ClaveIdempotenciaDuplicadaException`), su transacción se revierte completa y se responde con el comprobante de la primera.
- **Por qué:** Garantiza "aplicar una sola vez" incluso en concurrencia, sin bloqueos adicionales, y `1000` y `1000.00` se tratan como la misma intención.
- **Consecuencias y trade-offs:** La tabla crece sin límite (TTL pendiente, `RIESGOS.md` R-06). La PK compuesta se define en la migración 004 (la 001 la creaba solo por clave), para no editar un changeset ya aplicado.
- **Dónde se ve:** `RealizarTransferenciaUseCase.ejecutar` y `huella`, `IdempotenciaR2dbcAdapter`, `004-idempotencia-por-cliente.yaml`, `TransfersConcurrenciaIT`.

### D-14 `Idempotency-Key` obligatoria con formato UUID canónico
- **Tema:** seguridad
- **Contexto:** El contrato la define como UUID.
- **Alternativas consideradas:**
  - **Aceptar cualquier texto:** permite claves triviales y colisiones.
  - **`UUID.fromString`:** acepta formas no canónicas (`1-1-1-1-1`).
  - **Expresión regular 8-4-4-4-12 en hexadecimal:** solo UUID canónicos.
- **Decisión:** Validación con la expresión regular; si falla, 400 `DATOS_INVALIDOS`.
- **Por qué:** Respeta el contrato y reduce la probabilidad de colisión.
- **Consecuencias y trade-offs:** —
- **Dónde se ve:** `TransfersHandler.crearTransferencia`.

### D-15 Manejo de errores centralizado con formato `{codigo, mensaje}` sin detalles internos
- **Tema:** seguridad
- **Contexto:** "Todo error responde {codigo, mensaje} sin detalles internos".
- **Alternativas consideradas:**
  - **Manejo por endpoint:** reglas duplicadas.
  - **`ErrorWebExceptionHandler` global:** un solo mapa de excepción a status y código.
- **Decisión:** `GlobalErrorHandler` (`@Order(-2)`) con `switch` por tipo de excepción. Mensajes fijos para los 422, 409 y 500; los JSON mal formados, la ruta inexistente y el método no soportado también usan el formato del contrato.
- **Por qué:** Un solo punto para cumplir el contrato y evitar filtrar trazas, SQL o identificadores internos.
- **Consecuencias y trade-offs:** Cada excepción nueva requiere su `case`; la guía de extensión lo indica.
- **Dónde se ve:** `web/GlobalErrorHandler.java`, `GlobalErrorHandlerTest`.

### D-16 Protección del número de cuenta
- **Tema:** seguridad
- **Contexto:** "El número completo de cuenta no sale del servidor ni aparece en registros".
- **Alternativas consideradas:**
  - **Enmascarar en el front:** el número completo viajaría por la red y quedaría en el navegador.
  - **Enmascarar en el servidor y no exponer el número en ningún DTO:** el número completo nunca sale.
- **Decisión:** `Cuenta.numeroEnmascarado()` (`••••` + últimos 4); los DTOs no tienen campo de número completo; los logs no registran cuerpos ni cuentas.
- **Por qué:** La protección no depende del cliente.
- **Consecuencias y trade-offs:** —
- **Dónde se ve:** `Cuenta.numeroEnmascarado`, `CuentaResponse`, `RegistroAccesoFilter`.

### D-16b El navegador no guarda saldos ni montos: `Cache-Control: no-store` en la API
- **Tema:** seguridad
- **Contexto:** "El navegador no guarda números, saldos ni montos". Sin cabeceras, el navegador puede guardar en su caché de disco la respuesta del GET (saldos y topes).
- **Alternativas consideradas:**
  - **Confiar en el cliente:** el front no usa `localStorage`, pero no controla la caché HTTP.
  - **Cabeceras de respuesta en el servidor:** valen para cualquier cliente.
- **Decisión:**
  - `CabecerasSeguridadFilter` agrega `Cache-Control: no-store`, `Pragma: no-cache` y `X-Content-Type-Options: nosniff` a toda respuesta bajo `/api/`, también a las de error.
  - En el cliente, `autocomplete="off"` en monto y descripción, y nada en `localStorage` ni `sessionStorage`.
- **Por qué:** Cierra la fuga en la capa que la controla. Se verifica con pruebas unitarias y de integración (éxito y error).
- **Consecuencias y trade-offs:** Cada visita vuelve a consultar al servidor, que es lo deseado para datos financieros.
- **Dónde se ve:** `web/CabecerasSeguridadFilter.java`, `CabecerasSeguridadFilterTest`, `TransfersApiIT`; en el cliente, `transferencias-page.component.html`.

### D-17 Observabilidad: log de acceso por solicitud y traza de los 5xx
- **Tema:** operación
- **Contexto:** Sin logs propios, un 500 no deja rastro y no hay duración por solicitud, que fue justamente el dato que permitió analizar la v1.
- **Alternativas consideradas:**
  - **Solo logs de Spring:** sin duración ni status por solicitud.
  - **Micrometer + Actuator + trazas distribuidas:** lo ideal en producción; fuera del alcance de tiempo.
  - **`WebFilter` propio:** una línea por solicitud con método, ruta, status, `dur_ms` y cliente.
- **Decisión:** `RegistroAccesoFilter` (registra al confirmar la respuesta, así incluye los errores) + `GlobalErrorHandler` (traza de los 5xx; los rechazos de negocio solo con código). Los valores del cliente se sanean para evitar inyección en logs.
- **Por qué:** Da la mínima evidencia para diagnosticar un incidente como el del 1-dic sin exponer datos sensibles.
- **Consecuencias y trade-offs:** Logs de texto, no métricas agregadas; las métricas p95 y las alertas quedan como mejora.
- **Dónde se ve:** `web/RegistroAccesoFilter.java`, `RegistroAccesoFilterTest`.

### D-18 Estrategia de pruebas: pirámide, patrón AAA, H2 aislada por clase y concurrencia real
- **Tema:** pruebas
- **Contexto:** Las pruebas deben cubrir cada código del contrato, sus bordes, la idempotencia y la concurrencia, y correr con un solo comando.
- **Alternativas consideradas:**
  - **Solo pruebas de punta a punta:** lentas y difíciles de diagnosticar.
  - **Solo pruebas unitarias:** no detectan errores de SQL, transacciones ni bloqueos.
  - **Pirámide:** unitarias en `domain` y `application` (JUnit 5, AssertJ, Mockito, StepVerifier) e integración en `infrastructure` (WebTestClient sobre H2 real).
- **Decisión:** Pirámide con patrón AAA explícito; base H2 propia por clase de integración; concurrencia probada con **servidor real y solicitudes HTTP simultáneas**; JaCoCo con mínimo de 80 % de líneas y de ramas por módulo (falla el build si baja) y reporte unificado.
- **Por qué:** Cada regla se prueba en la capa más barata y las propiedades de concurrencia, atomicidad y SQL se prueban contra la BD real.
- **Consecuencias y trade-offs:** Las pruebas de integración tardan unos segundos; las de rendimiento se separaron en otra tarea (D-19).
- **Dónde se ve:** `*/src/test/java`, `build.gradle` (JaCoCo), `./gradlew jacocoReporteUnificado`.

### D-19 Medición de rendimiento como prueba JUnit con tag propio
- **Tema:** pruebas / rendimiento
- **Contexto:** Sección 6: GET con p95 ≤ 300 ms (50 concurrentes, 50.000 transferencias) y POST con p95 ≤ 500 ms.
- **Alternativas consideradas:**
  - **k6 o Gatling:** herramientas especializadas; requieren instalación aparte y un servidor levantado a mano.
  - **Prueba JUnit con `WebClient` y servidor embebido:** se ejecuta con Gradle, carga los datos sintéticos por SQL y falla si no se cumple el umbral.
- **Decisión:** `RendimientoIT` con `@Tag("rendimiento")` y la tarea `./gradlew :infrastructure:rendimientoTest`, que escribe `build/reports/rendimiento/resultados.md`. También verifica que el plan de ejecución use el índice compuesto.
- **Por qué:** Reproducible por cualquiera con un comando y sin dependencias externas.
- **Consecuencias y trade-offs:** El cliente y el servidor comparten la máquina y la BD es H2 en memoria: es un indicador, no un benchmark de producción.
- **Dónde se ve:** `RendimientoIT.java`, `infrastructure/build.gradle`.

### D-20 Tope diario configurable
- **Tema:** diseño
- **Contexto:** El tope es una política de negocio que puede cambiar.
- **Alternativas consideradas:** constante en el código / propiedad de configuración.
- **Decisión:** `transfers.tope-diario` (por defecto 10.000.000).
- **Por qué:** Cambiarlo no requiere recompilar; la guía de extensión agrega `tope-diario-terceros` de la misma forma.
- **Consecuencias y trade-offs:** La propiedad se inyecta en `UseCaseConfig` para los dos casos de uso.
- **Dónde se ve:** `application.yaml`, `UseCaseConfig`, `TransfersHandler`.

### D-21 Handler como traductor HTTP puro
- **Tema:** arquitectura
- **Contexto:** Si el handler resuelve idempotencia, huella, transacción o el tope del GET, la misma regla queda en dos lugares (handler y caso de uso) y se desalinea.
- **Alternativas consideradas:**
  - **Lógica en el handler:** menos clases, pero dos lugares para la misma regla y pruebas que necesitan Spring.
  - **Mover toda la regla a los casos de uso:** el handler solo valida el formato HTTP y traduce el resultado al contrato.
- **Decisión:** `TransfersHandler` solo depende de `ConsultarCuentasUseCase` y `RealizarTransferenciaUseCase`. El tope del GET lo calcula `ConsultarCuentasUseCase` (con `flatMapSequential`, que conserva el orden por id).
- **Por qué:** Una sola fuente de verdad por regla, probada de forma unitaria y sin Spring; el junior sabe dónde cambiar cada cosa.
- **Consecuencias y trade-offs:** Más tipos en `application` (`CuentaConTope`, `ResultadoTransferencia`, `ComprobanteTransferencia`).
- **Dónde se ve:** `web/TransfersHandler.java`, `application/usecase/*`.

### D-22 Reloj inyectable (`Clock`)
- **Tema:** pruebas / diseño
- **Contexto:** La fecha contable depende de la hora. Si el código lee `Instant.now()` directamente, el corte de las 20:00 y el tope no se pueden probar de punta a punta.
- **Alternativas consideradas:** `Instant.now()` directo / `Clock` como bean.
- **Decisión:** Bean `Clock` (UTC) en `UseCaseConfig`, inyectado en ambos casos de uso. Las pruebas lo reemplazan con `Clock.fixed`.
- **Por qué:** Pruebas deterministas del corte de las 20:00 y del tope. `TopeDiarioFechaContableIT` reproduce el ejemplo exacto del contrato (2026-12-09, tope disponible 2.500.000).
- **Consecuencias y trade-offs:** —
- **Dónde se ve:** `UseCaseConfig.reloj`, `TopeDiarioFechaContableIT`, `RealizarTransferenciaUseCaseTest`.

### D-23 Caché de festivos con TTL
- **Tema:** rendimiento
- **Contexto:** Los festivos cambian una vez al año pero se consultaban en cada GET y POST.
- **Alternativas consideradas:**
  - **Consultar siempre:** simple; una consulta extra por solicitud.
  - **Cargar una sola vez al arrancar:** no ve festivos cargados después.
  - **`Mono.cache` con TTL:** se reutiliza el valor y se refresca periódicamente.
- **Decisión:** `Mono.cache` con TTL configurable (`transfers.festivos.cache-ttl`, 1 h); los errores y los resultados vacíos no se guardan en caché.
- **Por qué:** Elimina una consulta por solicitud sin perder la posibilidad de actualizar festivos.
- **Consecuencias y trade-offs:** Un festivo nuevo tarda hasta el TTL en verse (`RIESGOS.md` R-12).
- **Dónde se ve:** `adapter/FestivosR2dbcAdapter.java`, `application.yaml`.

### D-24 Lo que decidí **no** hacer
- **Tema:** proceso
- **Contexto:** Tiempo limitado y alcance explícito ("No se espera: más de un corte vertical…").
- **Alternativas consideradas / decisión:**
  - **Spring Security / JWT:** no; la pasarela autentica (S-09, `RIESGOS.md` R-03).
  - **OpenAPI / Swagger:** no; el contrato es fijo y está en el enunciado.
  - **PostgreSQL en Docker:** no (D-05, `RIESGOS.md` R-02).
  - **Tabla de acumulados diarios:** no por ahora (D-09).
- **Por qué:** Priorizar la corrección del contrato, la concurrencia y el análisis del incidente.
- **Consecuencias y trade-offs:** Quedan listados en *Si tuviera más tiempo*.
- **Dónde se ve:** —

## Qué probé, qué no y por qué

**Comando único:** `./gradlew clean check` (pruebas + verificación de cobertura). Reporte unificado: `./gradlew jacocoReporteUnificado` → `build/reports/jacoco/unificado/html/index.html`.

| Nivel | Qué se prueba | Cantidad |
|---|---|---|
| Unitarias `domain` | Fecha contable (corte 20:00, fin de semana, festivos encadenados), invariantes de `Cuenta` (una cuenta bloqueada no se debita pero sí se acredita), `Transferencia`, `IdempotenciaTransferencia` y `ComprobanteTransferencia`, códigos de excepciones | 48 |
| Unitarias `application` | Casos de uso con reloj fijo: validaciones, idempotencia (repetición, conflicto, carrera con clave duplicada, huella), titularidad 403, reglas 422, topes en el borde, orden de bloqueo y escrituras, frontera transaccional, destino bloqueado acreditado, tope del GET y orden de las cuentas | 30 |
| `infrastructure` (unitarias + integración) | Validación del DTO, mapeo de errores, log de acceso, **cada código del contrato** de punta a punta, montos enteros, idempotencia, concurrencia real (saldo, tope, misma clave, transferencias cruzadas), atomicidad (rollback), `CHECK` de BD, **tope diario con reloj fijo** (ejemplo exacto del contrato), cabeceras `no-store` en éxito y error, y transferencia hacia cuenta bloqueada | 84 |
| **Total servidor** | | **162 pruebas, 0 fallos** |
| Cliente web (repositorio aparte) | Ver *Parte 2 — Cliente web* | 139 |

**Cobertura (JaCoCo unificado):** 99,6 % de líneas y 93,0 % de ramas. El build exige al menos 80 % de líneas y de ramas por módulo.

**Rendimiento** (`./gradlew :infrastructure:rendimientoTest`, 12 núcleos, Java 21, H2 en memoria; rango de varias corridas):

| Escenario | p95 | Umbral |
|---|---|---|
| GET cuentas, 50 concurrentes, cuenta con 50.000 transferencias | **≈ 100–111 ms** | ≤ 300 ms ✅ |
| POST, 50 concurrentes sobre 2 cuentas origen | **≈ 173–192 ms** | ≤ 500 ms ✅ |
| POST, 50 concurrentes sobre la misma cuenta (peor caso) | **≈ 113–148 ms** | ≤ 500 ms ✅ |

**No probado, y por qué:**
- **PostgreSQL real:** se usa H2 en modo PostgreSQL (D-05); los bloqueos y planes pueden diferir.
- **Varias réplicas del servicio:** los bloqueos son de BD, así que aplican igual, pero no se ejercitó.
- **Navegadores reales (Chrome, Edge, Firefox) y lectores de pantalla:** las pruebas del cliente corren en jsdom. La accesibilidad se verifica con axe-core y el contraste con la fórmula de WCAG, pero falta una pasada manual con NVDA o JAWS y en cada navegador.

## Lo que dejé fuera y por qué
- **Autenticación propia:** responsabilidad de la pasarela (S-09).
- **TTL de idempotencia:** no está en el contrato; registrado como riesgo.
- **Métricas (Micrometer/Actuator) y alertas:** hay logs de acceso; las métricas agregadas quedan para producción.
- **Tabla de acumulados diarios:** el `SUM` indexado cumple el objetivo (D-09).

## Si tuviera más tiempo
1. Pruebas de integración y de rendimiento contra PostgreSQL con Testcontainers (R-02).
2. Métricas de p95 por endpoint, espera de bloqueos y pool R2DBC con Micrometer, con alertas.
3. TTL y limpieza de la tabla `idempotencia` (R-06).
4. Traducir el timeout de bloqueo a 503 con `Retry-After` (R-11).
5. Verificación de arranque que exija festivos para los próximos 12 meses (R-01).
6. Ejecutar `rendimientoTest` en CI.
7. **Política de cuentas bloqueadas con el negocio.** Hoy se aplica literalmente el contrato: el bloqueo solo impide debitar y una cuenta destino BLOQUEADA recibe el crédito (S-04). En la banca real un bloqueo tiene **motivos** (embargo judicial, sospecha de fraude, inactividad, solicitud del cliente) y algunos también deben impedir créditos. Con más tiempo:
   - confirmar la regla con negocio y cumplimiento;
   - modelar el motivo del bloqueo (`motivo_bloqueo` en `cuentas`) y qué operaciones restringe cada uno (débito, crédito o ambos);
   - si se rechaza el crédito a un destino, definir con el dueño del contrato un código propio, porque `CUENTA_NO_HABILITADA` está definido solo para el origen;
   - mostrar en el front, junto a la cuenta destino, que está bloqueada y qué implica.

## Parte 2 — Cliente web

Repositorio aparte `transfers-web` (S-13). Angular 22, TypeScript `strict` y `strictTemplates`, componentes standalone, formularios reactivos y signals. Comando único de pruebas: `npm run test:ci` (**139 pruebas, 0 fallos**).

### C-01 Una pantalla, un servicio y reglas puras
- **Contexto:** Una sola pantalla ("Transferir entre mis cuentas") que no debe crecer más de lo pedido.
- **Alternativas consideradas:**
  - **Varios componentes pequeños** (lista, formulario, comprobante): más archivos y más comunicación entre ellos para una sola pantalla.
  - **Un componente de página con la lógica en piezas puras aparte:** reglas, reloj y corte contable fuera del componente.
- **Decisión:** `core/` (modelos del contrato, interceptor, cliente autenticado, reloj, corte contable) y `features/transferencias/` (servicio HTTP, reglas, validadores, página).
- **Por qué:** Lo que tiene lógica se prueba sin Angular; el componente solo orquesta.
- **Dónde se ve:** `src/app/core`, `src/app/features/transferencias`.

### C-02 Formularios reactivos (no Signal Forms)
- **Contexto:** El enunciado pide "formularios reactivos" (sección 6). Angular también ofrece Signal Forms, una API más reciente.
- **Alternativas consideradas:** Signal Forms / formularios reactivos / formularios de plantilla.
- **Decisión:** Formularios reactivos, con el estado de la pantalla en signals (`signal`, `computed`, `toSignal`).
- **Por qué:** Es lo que pide el enunciado, y es la API más madura y documentada; los signals cubren el estado de la pantalla sin cambiar la forma de validar.

### C-03 Validación espejo del servidor
- **Contexto:** "Cada regla del formulario se valida igual en cliente y servidor".
- **Alternativas consideradas:**
  - **Validadores sueltos dentro del componente:** se desalinean con el tiempo.
  - **Reglas puras en un solo archivo, probadas con los mismos casos que `TransferenciaRequestTest`:** cualquier diferencia rompe una prueba.
- **Decisión:**
  - `transferencia.reglas.ts`: monto entero de 1.000 a 5.000.000; descripción de 1 a 40 caracteres con `/^[\p{L}\p{N} .,-]+$/u` (las mismas clases de caracteres que el servidor; la longitud se valida aparte para dar un mensaje distinto).
  - El recorte replica `String.trim()` de Java (solo quita caracteres ≤ U+0020). El `trim()` de JS también quita el espacio duro, así que el cliente aceptaría algo que el servidor rechaza.
- **Por qué:** Un patrón como `[a-zA-Z]` rechazaría "nómina" o "Peña", que el servidor acepta; cualquier diferencia entre capas es un error que ve el usuario.
- **Dónde se ve:** `validators/transferencia.reglas.ts` y su `.spec`.

### C-04 Monto como texto en formato colombiano
- **Contexto:** `type="number"` acepta `e`, cambia el valor con la rueda del ratón y no admite separador de miles.
- **Alternativas consideradas:** `type="number"` / texto con máscara / texto con `inputmode="numeric"` e interpretación tolerante.
- **Decisión:** Texto con `inputmode="numeric"`. Se acepta `250000`, `250.000` o `$ 250.000`; se rechaza `1000,5` (la coma es decimal en Colombia), `1e3` y `25.00`.
- **Por qué:** Es como escribe montos una persona en Colombia, y sigue siendo un entero exacto al enviarlo.

### C-05 Idempotency-Key por intención
- **Contexto:** Un reenvío no debe aplicar la transferencia dos veces.
- **Decisión:** `crypto.randomUUID()` por intención. La clave **se conserva** si se reintenta sin cambiar datos y **cambia** cuando cambian los datos o después de un éxito.
- **Por qué:** Un reintento tras un error de red devuelve el comprobante original en lugar de duplicar; una intención nueva no choca con 409.

### C-06 Sin reintentos automáticos (lección del incidente)
- **Contexto:** En la v1, los reintentos inmediatos del cliente multiplicaron ×4 la carga (`INCIDENTE.md`).
- **Alternativas consideradas:** reintentos automáticos con backoff y jitter / reintento manual informado.
- **Decisión:**
  - Ningún reintento automático; el botón queda deshabilitado mientras se procesa.
  - Ante un error de red o un 5xx, el resultado es **incierto**: se informa que reintentar sin cambiar los datos no duplica y se recargan los saldos para que la persona vea si se aplicó.
  - Ante un 4xx el resultado es seguro (no se aplicó) y no se recarga.
- **Por qué:** Cero amplificación de carga en un pico, y la persona decide con información real.

### C-07 Pantalla abierta 30 minutos
- **Contexto:** Si la pantalla cruza las 20:00, la fecha contable y el tope mostrados dejan de valer.
- **Decisión:**
  - Se muestra la fecha contable a la que corresponden saldos y topes.
  - Se recargan las cuentas al volver a la pestaña (si los datos tienen más de 1 minuto), a las **20:00 de Colombia** (cuando cambia la fecha contable) y después de cada transferencia.
  - La hora sale de un reloj inyectable (`RELOJ`), para probarlo de forma determinista.
- **Por qué:** El corte de las 20:00 es el único momento del día en que cambia la fecha contable.
- **Dónde se ve:** `core/tiempo/corte-contable.ts`, `core/tiempo/reloj.ts`.

### C-08 Fechas contables sin desplazamiento por zona horaria
- **Contexto:** Angular interpreta `"2026-12-09"` como fecha **local**. Formatearla con `'UTC'` la corre al 8 de diciembre en navegadores con desfase positivo (por ejemplo Tokio).
- **Decisión:** `date: 'longDate'` sin zona. Se prueba en cinco zonas horarias y se comprobó que la prueba falla si alguien vuelve a poner `'UTC'`.
- **Por qué:** Es un error que no se ve desde Colombia, justamente donde se desarrolla.

### C-09 Accesibilidad WCAG 2.2 AA
- **Decisión:**
  - `lang="es"`; cada campo con `required`, `aria-invalid` y `aria-describedby` (ayuda y error).
  - Al enviar con errores, el foco va al primer campo inválido; al aplicar, al título del comprobante.
  - Región `role="status"` permanente para carga y actualización; errores del servidor con `role="alert"`.
  - Número enmascarado oculto para lectores y reemplazado por "terminada en 4821".
  - Contraste: 16 pares texto/fondo, borde y foco verificados con la fórmula de WCAG.
- **Revisión automática:** axe-core (reglas WCAG 2.0, 2.1 y 2.2, niveles A y AA) en 6 estados de la pantalla, más un **control negativo** que demuestra que la revisión sí detecta fallas. jsdom no dibuja la página, así que el contraste se verifica aparte.
- **Dónde se ve:** `transferencias-page.a11y.spec.ts`, `paleta-contraste.spec.ts`.

### C-10 Protección de datos en el navegador
- **Decisión:**
  - Nada en `localStorage` ni `sessionStorage` (hay una prueba que lo verifica).
  - `autocomplete="off"` en monto y descripción.
  - `Cache-Control: no-store` desde el servidor (D-16b).
  - El interceptor agrega `X-Cliente-Id` **solo** a `/api/`; nunca a otros dominios.
  - El cliente simulado `CLI-0007` está en un solo lugar (`CLIENTE_AUTENTICADO`).
- **Por qué:** "El navegador no guarda números, saldos ni montos".

### C-11 Un mensaje por código del contrato
- **Decisión:** Tabla `MENSAJES_ERROR_CONTRATO` con los 7 códigos, más mensajes propios para resultados inciertos y errores sin cuerpo del contrato. Nunca se muestra el `mensaje` técnico del servidor ni detalles internos.
- **Por qué:** Mensajes claros y consistentes, y una prueba falla si se agrega un código sin mensaje.

### C-12 Pruebas de componente con interacción real
- **Alternativas consideradas:** llamar métodos del componente / operar el DOM como una persona.
- **Decisión:**
  - Vitest con TestBed y un *Page Object* que selecciona, escribe y hace clic.
  - Servicio e interceptor probados con `HttpTestingController`.
  - Las pruebas usan el mismo locale `es-CO` que la aplicación, así que los montos se ven como los ve el usuario (`$ 7.850.000`).
- **Por qué:** Prueba lo que la persona ve y hace; un refactor interno no rompe las pruebas.

### C-13 Proxy de desarrollo en lugar de CORS
- **Decisión:** `proxy.conf.json` redirige `/api` a `http://localhost:8080`.
- **Por qué:** Supuesto: en producción la pasarela publica el cliente y la API bajo el mismo dominio, así que CORS no hace falta; abrirlo en el servicio solo amplía la superficie de ataque.
