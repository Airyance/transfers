# Microservicio de Transferencias - Banco Cordillera

Microservicio reactivo desarrollado en Java 21 y Spring Boot 4.1.3 con Spring WebFlux, R2DBC, H2 en memoria y Liquibase, organizado bajo arquitectura hexagonal en un proyecto multimódulo Gradle (`domain`, `application`, `infrastructure`).

## Estructura del proyecto

* `domain/`: Modelos inmutables (`record`), excepciones de negocio y reglas puras (como el cálculo de `fechaContable` en `America/Bogota`), sin dependencias de frameworks.
* `application/`: Puertos (repositorios, festivos, transacción) y casos de uso reactivos sobre `Mono`/`Flux`: idempotencia, bloqueo de cuentas, reglas y topes.
* `infrastructure/`: Adaptadores WebFlux, acceso reactivo a datos mediante `DatabaseClient` (R2DBC), migraciones declarativas con Liquibase, configuración de transaccionalidad y clase principal `TransfersApplication`.
* `gradle/libs.versions.toml`: Catálogo centralizado de versiones y librerías para todos los módulos.

## Requisitos previos

* JDK 21 configurado en el entorno o gestionado mediante Gradle Toolchain.
* Gradle Wrapper (`./gradlew` o `gradlew.bat` en la raíz del proyecto).

## Paso a paso para ejecutar y verificar

### 1. Compilar el multimódulo

Desde la raíz del proyecto (`transfers`), compila todos los módulos y verifica que no haya dependencias cruzadas indebidas:

```bash
./gradlew clean build
```

### 2. Revisar migraciones y datos semilla

Al iniciar el servicio, Liquibase ejecuta automáticamente el changelog maestro definido en:

infrastructure/src/main/resources/changelog/db.changelog-master.yaml

Este changelog contiene las siguientes migraciones:

- 001-schema-inicial.yaml: crea las tablas cuentas, transferencias, festivos e idempotencia, junto con el índice compuesto idx_transferencia_origen_fecha para optimizar el cálculo del acumulado diario por cuenta origen y fecha contable.

- 002-datos-semilla.yaml: carga las cuentas iniciales, los días festivos y las transferencias históricas de referencia con sus marcas de tiempo en UTC y fecha contable asignada.

- 003-restricciones-integridad.yaml: agrega la restricción `CHECK (saldo_disponible >= 0)` como última barrera contra saldos negativos.

- 004-idempotencia-por-cliente.yaml: cambia la clave primaria de `idempotencia` a `(idempotency_key, cliente_id)`.

### 3. Arrancar el microservicio

Ejecuta la aplicación desde el módulo infrastructure:

```bash
./gradlew :infrastructure:bootRun
```

La aplicación expone el servicio en:

http://localhost:8080

La aplicación utiliza H2 en memoria (DB_CLOSE_DELAY=-1 para mantener la base de datos activa durante el ciclo de vida del proceso).

### 4. Datos en memoria

La base H2 vive **dentro del proceso** del servicio (`r2dbc:h2:mem:///cordillera_db`), así que una herramienta externa (IntelliJ, DBeaver) que abra `jdbc:h2:mem:...` crea otra base vacía en su propio proceso. Para ver los datos, usa la API (sección 6) o las pruebas de integración. Los datos se recargan desde Liquibase en cada arranque.

### 5. Ejecutar pruebas

Todas las pruebas (unitarias e integración) y la verificación de cobertura, con un solo comando:

```bash
./gradlew clean check
```

| Comando | Qué hace | Resultado |
|---|---|---|
| `./gradlew test` | Pruebas unitarias e integración de los tres módulos | `*/build/reports/tests/test/index.html` |
| `./gradlew check` | Lo anterior + verificación de cobertura mínima (JaCoCo) | Falla si un módulo queda bajo el mínimo |
| `./gradlew jacocoReporteUnificado` | Reporte de cobertura unificado de todos los módulos | `build/reports/jacoco/unificado/html/index.html` |
| `./gradlew :infrastructure:rendimientoTest` | Medición no funcional: p95 de GET (50 concurrentes, 50.000 transferencias) y POST | `infrastructure/build/reports/rendimiento/resultados.md` |

La prueba de rendimiento no corre con `test` (tiene el tag `rendimiento`) para no alargar el ciclo normal.

### 6. Pruebas de consumo con `curl`

*(En PowerShell de Windows, ejecuta `curl.exe` explícitamente para evitar el alias de `Invoke-WebRequest`).*

**Consultar las cuentas de un cliente**

```bash
curl -i -X GET "http://localhost:8080/api/v1/clientes/CLI-0007/cuentas" \
  -H "Accept: application/json" \
  -H "X-Cliente-Id: CLI-0007"
```

**Crear una transferencia** (responde `201` con el comprobante)

```bash
curl -i -X POST "http://localhost:8080/api/v1/transferencias" \
  -H "Content-Type: application/json" \
  -H "Accept: application/json" \
  -H "X-Cliente-Id: CLI-0007" \
  -H "Idempotency-Key: 11111111-1111-4111-8111-111111111111" \
  -d '{"cuentaOrigenId": "CTA-7Q2M", "cuentaDestinoId": "CTA-3K9D", "monto": 250000, "descripcion": "Pago arriendo"}'
```

**Idempotencia**

- Repetir **exactamente** el comando anterior (misma clave y mismo cuerpo) devuelve el mismo comprobante y no vuelve a debitar.
- Usar la misma clave con otro contenido (por ejemplo `"monto": 150000`) responde `409 IDEMPOTENCIA_CONFLICTO`.
- Para una transferencia nueva, usa otra `Idempotency-Key` (UUID).

## Cliente web

La pantalla "Transferir entre mis cuentas" (Angular 22) vive en un **repositorio aparte**, `transfers-web` (supuesto S-13 en `DECISIONES.md`). Con este servicio corriendo en `http://localhost:8080`:

```bash
npm ci
npm start          # http://localhost:4200; el proxy redirige /api a :8080
npm run test:ci    # pruebas del cliente, incluida la revisión de accesibilidad con axe
```

## Documentación

| Archivo | Contenido |
|---|---|
| `DECISIONES.md` | Supuestos, decisiones del servidor (D-xx) y del cliente (C-xx), qué se probó y qué no |
| `INCIDENTE.md` | Análisis del incidente de la v1: cronología, hipótesis descartadas, causa raíz y cómo la v2 lo evita |
| `RIESGOS.md` | Riesgos técnicos con probabilidad, impacto y mitigación |
| `GUIA-EXTENSION.md` | Cómo agregar transferencias a cuentas de otros clientes con tope propio de 3.000.000 |
