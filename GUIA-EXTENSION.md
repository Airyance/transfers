# Guía de extensión: transferencias a cuentas de otros clientes del banco

**Para quién:** un desarrollador junior que debe extender el corte vertical sin ayuda.
**Objetivo:** permitir transferir desde una cuenta propia a una cuenta de **otro cliente del banco**, con un **tope diario propio de 3.000.000**.

Antes de escribir código, lee la sección 1 (reglas) y la 2 (cómo está armado el servicio). Después sigue los pasos en orden: cada uno termina con pruebas en verde y un commit pequeño.

---

## 1. Reglas de negocio de la extensión

| # | Regla | De dónde sale |
|---|---|---|
| R1 | La cuenta **origen** debe pertenecer al cliente autenticado (`X-Cliente-Id`), estar ACTIVA y tener saldo. | Igual que hoy. |
| R2 | La cuenta **destino** debe existir y pertenecer a **otro** cliente. Para una cuenta propia se usa el endpoint actual. Un destino BLOQUEADO recibe el crédito, igual que hoy (supuesto S-04). | Supuesto: así cada flujo tiene un solo tope y una sola regla de titularidad. |
| R3 | **Tope de terceros:** lo transferido a terceros desde la cuenta origen en la fecha contable + el monto ≤ **3.000.000**. | Enunciado. |
| R4 | **Tope general:** todo lo que sale de la cuenta en la fecha contable (propias + terceros) + el monto ≤ **10.000.000**. | Glosario: "máximo que puede **salir de una cuenta** en una misma fecha contable". El tope de terceros es un sub-tope, no lo reemplaza. |
| R5 | Monto, descripción, idempotencia, fecha contable y atomicidad funcionan igual que en la transferencia propia. | Contrato 4.2. |
| R6 | La respuesta **no** revela datos del cliente destino (nombre, saldo ni número completo). | Requisito de seguridad de la sección 6. |

> Si producto define otra cosa (por ejemplo, que el tope de terceros **no** cuente dentro de los 10.000.000), cambia solo la consulta del paso 5 y regístralo en `DECISIONES.md`.

## 2. Cómo está armado el servicio (lo mínimo que debes conocer)

```
domain/          Reglas puras: Cuenta, Transferencia, CalculadoraFechaContable, excepciones con código.
application/     Puertos (interfaces) y casos de uso. Solo depende de domain y reactor-core.
infrastructure/  Spring: router, handler, GlobalErrorHandler, adaptadores R2DBC, Liquibase, configuración.
```

Flujo de un POST hoy:
`TransfersRouter` → `TransfersHandler.crearTransferencia` (solo HTTP: encabezados, validación del cuerpo, armado del comando y traducción de la respuesta) → `RealizarTransferenciaUseCase.ejecutar` (idempotencia, transacción, bloqueo de cuentas, reglas, topes, débito y crédito, comprobante) → adaptadores R2DBC → H2.

Las reglas de negocio viven **solo** en los casos de uso; el handler no accede a repositorios.

Tres cosas que **no** debes romper:

1. **Concurrencia.** El caso de uso bloquea las filas de origen y destino (`bloquearPorId`, `SELECT ... FOR UPDATE`) **ordenadas por id** antes de leer saldo y acumulado. Las sumas de los topes deben calcularse **después** de ese bloqueo; si no, dos solicitudes simultáneas podrían pasar el tope.
2. **Atomicidad.** La ejecución nueva corre dentro de `ejecutorTransaccional.enTransaccion(...)` en el caso de uso (puerto `EjecutorTransaccional`, implementado con `TransactionalOperator`). Todo lo que escribas debe quedar dentro de ese flujo. No hagas `subscribe()` ni bloqueos.
3. **Rendimiento.** Nunca traigas el historial de transferencias a memoria para sumar: usa `SUM` en SQL con un índice que empiece por `cuenta_origen_id, fecha_contable` (ver `INCIDENTE.md`).

## 3. Paso 1: Contrato del nuevo endpoint (escríbelo antes de programar)

No se modifica el contrato existente: se **agrega** una ruta.

```text
POST /api/v1/transferencias/terceros
Encabezados: X-Cliente-Id, Idempotency-Key (UUID)
{"cuentaOrigenId":"CTA-7Q2M","cuentaDestinoId":"CTA-5R6T","monto":250000,"descripcion":"Pago proveedor"}

201 {"id":"TRF-...","estado":"APLICADA","fechaContable":"2026-12-09","monto":250000,"saldoDisponibleOrigen":7600000}
400 DATOS_INVALIDOS              mismas reglas de monto y descripción que hoy
403 ACCESO_DENEGADO              cuenta origen de otro cliente, o cuenta destino inexistente
409 IDEMPOTENCIA_CONFLICTO       igual que hoy
422 MISMA_CUENTA                 origen y destino iguales
422 DESTINO_ES_CUENTA_PROPIA     la cuenta destino es del mismo cliente (usar /transferencias)
422 CUENTA_NO_HABILITADA         origen BLOQUEADA (igual que hoy: un destino bloqueado sí recibe, supuesto S-04)
422 SALDO_INSUFICIENTE
422 TOPE_TERCEROS_EXCEDIDO       terceros del día + monto > 3.000.000
422 TOPE_DIARIO_EXCEDIDO         todo lo que sale en el día + monto > 10.000.000
```

Pídele al equipo del front que revise el contrato antes de seguir.

## 4. Paso 2: Migración de base de datos

Crea `infrastructure/src/main/resources/changelog/005-transferencias-terceros.yaml` y agrégalo **al final** de `db.changelog-master.yaml`. **Nunca edites** un changeset ya aplicado (001–004): Liquibase guarda su checksum y fallaría.

```yaml
databaseChangeLog:
  - changeSet:
      id: 005-tipo-transferencia
      author: <tu-usuario>
      changes:
        - addColumn:
            tableName: transferencias
            columns:
              - column:
                  name: tipo
                  type: varchar(20)
                  defaultValue: PROPIA
                  constraints:
                    nullable: false
        - createIndex:
            indexName: idx_transferencia_origen_fecha_tipo
            tableName: transferencias
            columns:
              - column: { name: cuenta_origen_id }
              - column: { name: fecha_contable }
              - column: { name: tipo }
              - column: { name: estado }
```

El `defaultValue` deja todas las transferencias existentes como `PROPIA`.

**Verifica:** `./gradlew :infrastructure:test` (los IT arrancan Liquibase sobre una H2 nueva).

## 5. Paso 3: Dominio (`domain`)

1. En `Transferencia` agrega `enum TipoTransferencia { PROPIA, TERCEROS }`, el campo `tipo` (obligatorio en el constructor compacto) y un parámetro `tipo` en `crearCompletada`.
2. Crea dos excepciones que extiendan `ExcepcionDominio`, siguiendo el ejemplo de `MismaCuentaException`:
   - `TopeTercerosExcedidoException` con código `TOPE_TERCEROS_EXCEDIDO`;
   - `DestinoEsCuentaPropiaException` con código `DESTINO_ES_CUENTA_PROPIA`.
3. **Pruebas** (AAA): `TransferenciaTest` (tipo nulo → NPE; `crearCompletada` conserva el tipo) y `ExcepcionesDominioTest` (agrega las dos excepciones al `@MethodSource`).

## 6. Paso 4: Puerto y adaptador del acumulado

1. En `TransferenciaRepositoryPort` agrega:
   ```java
   Mono<BigDecimal> consultarMontoAcumuladoDiaPorTipo(String cuentaOrigenId, LocalDate fechaContable,
                                                       Transferencia.TipoTransferencia tipo);
   ```
   `consultarMontoAcumuladoDia` (sin tipo) se mantiene: sigue siendo el total que sale de la cuenta (R4).
2. En `TransferenciaR2dbcAdapter`:
   - implementa el método con la misma consulta `SUM` agregando `AND tipo = :tipo`;
   - en `guardar`, agrega la columna `tipo` al `INSERT` (`.bind("tipo", transferencia.tipo().name())`).
3. **Pruebas:** un IT del adaptador que inserte transferencias PROPIA y TERCEROS en la misma fecha y verifique que cada suma cuenta solo lo suyo.

## 7. Paso 5: Caso de uso (`application`)

No copies `RealizarTransferenciaUseCase`. Agrega el tipo al comando y ramifica solo lo que cambia:

1. Agrega `TipoTransferencia tipo` a `ComandoTransferencia`.
2. Agrega `BigDecimal topeDiarioTerceros` al constructor (`Objects.requireNonNull`). La hora sale del `Clock` inyectado: nunca uses `Instant.now()` ni `LocalDate.now()`.
3. En `validarYAplicar`, regla de titularidad del destino:
   - `PROPIA`: el destino debe ser del cliente (como hoy, `AccesoDenegadoException`).
   - `TERCEROS`: si el destino **es** del cliente → `DestinoEsCuentaPropiaException`.
4. Topes, **después** del bloqueo de cuentas (ya ocurre en `bloquearCuentasEnOrden`):
   - siempre: `consultarMontoAcumuladoDia` + monto > `topeDiario` → `TopeDiarioExcedidoException`;
   - si es `TERCEROS`: `consultarMontoAcumuladoDiaPorTipo(..., TERCEROS)` + monto > `topeDiarioTerceros` → `TopeTercerosExcedidoException`.
5. Pasa `cmd.tipo()` a `Transferencia.crearCompletada`.
6. **Pruebas** en `RealizarTransferenciaUseCaseTest` (Mockito + StepVerifier, patrón AAA):
   - destino propio en flujo TERCEROS → `DestinoEsCuentaPropiaException`;
   - terceros acumulado 2.000.000 + 1.000.000 = 3.000.000 → **permitido** (borde);
   - terceros acumulado 2.000.000 + 1.000.001 → `TopeTercerosExcedidoException`;
   - total del día 9.500.000 + 600.000 (terceros en 0) → `TopeDiarioExcedidoException`;
   - en los caminos de error, `verify(..., never()).debitar(...)`;
   - el flujo PROPIA sigue pasando sus pruebas sin cambios.

## 8. Paso 6: Configuración

1. `application.yaml`:
   ```yaml
   transfers:
     tope-diario: 10000000
     tope-diario-terceros: 3000000
   ```
2. `UseCaseConfig.realizarTransferenciaUseCase`: inyecta `@Value("${transfers.tope-diario-terceros:3000000}") BigDecimal topeDiarioTerceros` y pásalo al constructor.

## 9. Paso 7: Web (`infrastructure`)

1. `TransfersRouter`: agrega `.POST("/transferencias/terceros", handler::crearTransferenciaTerceros)`.
2. `TransfersHandler`: crea `crearTransferenciaTerceros`, que reutiliza la misma validación de encabezados y cuerpo y arma el `ComandoTransferencia` con `tipo = TERCEROS`. Extrae un método privado común para no duplicar código. El handler **no** debe contener reglas de negocio.
3. **Idempotencia** (en `RealizarTransferenciaUseCase.huella`): agrega `cmd.tipo()` al texto canónico de la huella. Así, la misma `Idempotency-Key` usada en `/transferencias` y en `/transferencias/terceros` responde **409** y no devuelve el comprobante del otro flujo. Agrega una prueba unitaria de `huella` con tipos distintos.
4. `GlobalErrorHandler`: agrega dos `case` en `resolver`, **antes** de `default`:
   - `TopeTercerosExcedidoException` → 422 `TOPE_TERCEROS_EXCEDIDO`, "La transferencia supera el tope diario para cuentas de terceros.";
   - `DestinoEsCuentaPropiaException` → 422 `DESTINO_ES_CUENTA_PROPIA`.
5. **No** devuelvas en la respuesta el saldo, el nombre ni el número del destino (R6).
6. **Pruebas:**
   - `GlobalErrorHandlerTest`: dos filas nuevas en `mapeoExcepciones`.
   - `TransfersApiIT`: un `@Nested` nuevo con 201 (CLI-0007 → CTA-5R6T de CLI-0012), 403 destino inexistente, 422 destino propio, 422 tope de terceros (tres transferencias de 1.000.000 pasan y la cuarta falla) y 409 con la misma clave en ambos endpoints.
   - `TransfersConcurrenciaIT`: 10 solicitudes simultáneas de 1.000.000 a terceros → exactamente 3 aplicadas.

## 10. Paso 8: Documentación y cierre

- [ ] `README.md`: ejemplo `curl` del nuevo endpoint.
- [ ] `DECISIONES.md`: una entrada D-XX (sub-tope frente a tope independiente, endpoint nuevo frente a campo `tipo` en el cuerpo) y los supuestos R2 y R4.
- [ ] `RIESGOS.md`: fraude o error de digitación en el destino (sugiere confirmación en el front), y crecimiento de la tabla por tipo.
- [ ] `./gradlew clean check` en verde (cobertura incluida).
- [ ] `./gradlew :infrastructure:rendimientoTest` sigue cumpliendo los umbrales.
- [ ] Commits pequeños: migración → dominio → puerto/adaptador → caso de uso → web → documentación.

## 11. Errores comunes a evitar

| Error | Consecuencia | Cómo evitarlo |
|---|---|---|
| Sumar el tope de terceros **antes** de bloquear las cuentas | Dos solicitudes simultáneas superan los 3.000.000 | Calcula los topes dentro de `validarYAplicar`, que corre después de `bloquearCuentasEnOrden`. |
| Traer las transferencias del día a memoria y filtrar con streams | Mismo problema que el incidente de la v1 | `SUM` en SQL con índice. |
| Editar `001-schema-inicial.yaml` | Liquibase falla por checksum en entornos ya migrados | Siempre un changeset nuevo. |
| Duplicar el caso de uso o el handler completo | Dos lugares para cada regla y errores que divergen | Parametriza por `tipo`. |
| Mostrar datos del cliente destino en errores o respuestas | Fuga de datos de terceros | Mensajes genéricos; solo códigos del contrato. |
| Usar `LocalDate.now()` para el tope | Tope en la fecha equivocada (defecto de la v1) | Usa siempre `CalculadoraFechaContable`. |
