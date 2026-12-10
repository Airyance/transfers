# Análisis del incidente — Pantalla de transferencias, versión 1 (1 de diciembre de 2026)

> Fuente: extracto de 30 líneas de registros de la sección 4.1 del enunciado. Las líneas se citan como **L01…L30**.
> Las horas son de Colombia (UTC-5), tal como aparecen en los registros.

## 1. Resumen

| | |
|---|---|
| **Síntoma** | Desde la mañana del 1-dic la pantalla de transferencias no carga las cuentas: 37 % de errores de carga (81 % Pyme, 22 % Persona) (L26) y 1.284 casos en soporte (L29). |
| **Disparador** | Habilitación del segmento Pyme a las 06:00 (L02): cuentas con 0,9 a 1,6 millones de filas en `transferencia`. |
| **Causa raíz** | **Capa servidor / acceso a datos (API + consulta SQL).** `CuentaService.topeDisponible` lee **todo el historial** de la cuenta (`SELECT * … WHERE cuenta_origen_id = $1`) y filtra y suma **en memoria** (L24, L22). El índice solo cubre `cuenta_origen_id` (L23), así que el costo de cada carga de pantalla crece con el historial de la cuenta, no con las transferencias del día. |
| **Amplificador** | **Capa cliente (web v1.4.2):** 3 reintentos **inmediatos** ante timeout o 5xx (L01, L08) con timeout de 5 s (L07), menor que el tiempo real de respuesta. Multiplica ×4 la carga sobre una base de datos ya saturada (L17, L22). |
| **Defecto funcional adicional** | L24 filtra por `LocalDate.now()` (fecha calendario del servidor en UTC), no por **fecha contable** de Colombia: ignora el corte de las 8:00 p. m., fines de semana y festivos, y después de las 7:00 p. m. hora Colombia (00:00 UTC) ya cuenta "otro día". El tope mostrado era incorrecto incluso sin carga. |
| **Recuperación** | No hubo corrección: la latencia baja cuando baja el tráfico (L27: 9 pantallas/min, p95 410 ms; L28: 0,4 % de errores). |

## 2. Cronología

| Hora (COT) | Línea | Evento | Lectura |
|---|---|---|---|
| 27-nov 22:15 | L01 | Despliegue de banca-web v1.4.2: interceptor con 3 reintentos inmediatos ante timeout o 5xx. | Cambio en el cliente 4 días **antes** del incidente; sin efecto visible hasta el 1-dic. |
| 1-dic 06:00 | L02 | Se habilita el segmento PYME (3.200 cuentas). | **Disparador.** |
| 08:41 | L03–L04 | GET cuentas de un cliente Persona: 44 ms; consulta de 287 filas en 5 ms. | Con historial pequeño, el diseño funciona. |
| 08:55 | L05–L06 | Consulta de una cuenta Pyme: **1.402.118 filas en 2.710 ms**; GET cuentas Pyme: 3.920 ms. | El costo es proporcional al historial: ~4.900 veces más filas que en L04. |
| 09:02:44–59 | L07–L11 | El web hace timeout a los 5 s y reintenta 3 veces con espera 0; al 4.º intento muestra "No pudimos cargar tus cuentas". | Cada pantalla genera 4 solicitudes; ninguna puede terminar en 5 s. |
| 09:03:05 | L12 | Pool R2DBC 20/20 con 318 solicitudes en espera. | Síntoma: las conexiones están ocupadas por consultas lentas. |
| 09:03:09 | L13 | GET responde 500 `R2dbcTimeoutException` a los 10 s. | Síntoma del pool agotado. |
| 09:03:11 | L14 | Pausa de GC de 640 ms con el heap al 92 %. | Síntoma: cada solicitud trae cientos de miles de filas a la JVM. |
| 09:03:15 | L15 | Cliente **Persona** tarda 6.120 ms. | Daño colateral: el recurso compartido (BD) está saturado. |
| 09:04 | L16 | El certificado TLS de la pasarela vence en 19 días. | Ruido, no relacionado. |
| 09:05 | L17 | 287 GET/min frente a 72 pantallas/min. | ≈ 4 solicitudes por pantalla: los reintentos multiplican ×4. |
| 09:05 | L18 | BD: CPU 97 %, **6,9 M filas leídas/s**. | **Cuello de botella: la base de datos.** |
| 09:06:30 | L19 | Se escala la API de 4 a 8 réplicas (p95 > 5 s). | Mitigación sobre la capa equivocada. |
| 09:10 | L20–L21 | p95 9.840 ms con 8 réplicas; BD 99 %. Persona: p95 6.200 ms (frente a 52 ms el 30-nov). | Escalar la API **no mejora**: confirma que el límite está en la BD. |
| 09:12 | L22–L23 | DBA: consulta top `SELECT * FROM transferencia WHERE cuenta_origen_id = $1`: 37.200 ejecuciones/h, 674.000 filas promedio. Índices: solo PK e `ix_transf_origen(cuenta_origen_id)`. | **Evidencia de la causa raíz en datos.** |
| 09:12:40 | L24 | Revisión de código: `findByCuentaOrigenId(id).filter(fecha == LocalDate.now()).map(monto).reduce(sum)`. | **Causa raíz en código** + defecto de fecha contable. |
| 09:13 | L25 | Propuesta: pool de 20 a 200 y timeout del web a 30 s. | Empeoraría la saturación (ver §3). |
| 09:20 | L26 | Errores de carga 37 %: Pyme 81 %, Persona 22 %. | Impacto en clientes. |
| 11:30 | L27 | p95 410 ms con 9 pantallas/min. | Recupera porque baja la demanda, no por una corrección. |
| 12:00 | L28 | Errores de carga 0,4 %. | El problema reaparecerá en el próximo pico. |
| 14:00 | L29 | 1.284 casos "no cargan mis cuentas". | Impacto en soporte. |
| 14:05 | L30 | Producto afirma que el problema es la v1.4.2 del web y propone revertirla. | Hipótesis incorrecta (ver §3). |

## 3. Hipótesis descartadas

| # | Hipótesis | Evidencia en contra (líneas) | Veredicto |
|---|---|---|---|
| H1 | **"El problema es la versión 1.4.2 del web; hay que revertirla"** (L30) | La v1.4.2 está en producción desde el 27-nov (L01) sin incidentes hasta que se habilita Pyme (L02). A las 08:41 Persona responde en 44 ms con la v1.4.2 ya desplegada (L03). La lentitud nace en la API y la BD **antes** de cualquier reintento: 2.710 ms en la consulta (L05) y 3.920 ms en el GET (L06) a las 08:55, antes del primer timeout (L07, 09:02). | **Descartada como causa raíz.** Es un **amplificador** (×4, ver §4). Revertirla bajaría la carga, pero cada pantalla Pyme seguiría leyendo ~1,1 M filas y tardando varios segundos (L05–L06). |
| H2 | **El pool R2DBC es pequeño** (L12–L13) y hay que subirlo a 200 (L25) | Las conexiones están ocupadas porque cada consulta tarda segundos sobre una BD al 97–99 % de CPU (L18, L20). Más conexiones significan más consultas concurrentes contra una BD ya saturada, y un timeout web de 30 s solo esconde el error y deja al usuario esperando. | **Descartada.** Es un síntoma; la propuesta L25 empeoraría la situación. |
| H3 | **Falta capacidad en la API** (L19) | Al pasar de 4 a 8 réplicas, el p95 sigue en 9.840 ms y la BD sube al 99 % (L20). | **Descartada.** El cuello de botella es la BD (L18). |
| H4 | **Problema de memoria o GC en la JVM** (L14) | Las pausas de GC son consecuencia de cargar en memoria cientos de miles de filas por solicitud (L22: 674.000 en promedio; L24: filtro en memoria). | **Descartada como causa.** Es un efecto. |
| H5 | **Certificado TLS de la pasarela** (L16) | Vence en 19 días; no hay errores de handshake ni de conexión, y el tráfico llega a la API (L17). | **Descartada.** No relacionada. |
| H6 | **Problema propio del segmento Persona** (L15, L21, L26: 22 %) | Persona tenía p95 de 52 ms el 30-nov (L21) y se degrada solo cuando la BD compartida se satura con Pyme. | **Descartada.** Daño colateral de la misma causa. |

## 4. Carga estimada con los volúmenes de la sección 4.1

**Solicitudes en el pico de 9:00 a 10:00 a. m.**

| Concepto | Persona | Pyme | Total |
|---|---|---|---|
| Pantallas abiertas por hora | 2.400 | 1.900 | 4.300 (≈ 72/min, coincide con L17) |
| Cuentas por cliente → consultas por pantalla | 1,5 | 3 | |
| Consultas `transferenciasPorCuentaOrigen` por hora, **sin** reintentos | 3.600 | 5.700 | **9.300** |
| Con reintentos (×4: 1 intento + 3 reintentos, L07–L11, L17) | 14.400 | 22.800 | **37.200**, exactamente las ejecuciones de L22 |

**Filas leídas.**

- Pyme: 0,9 a 1,6 M filas por cuenta (sección 4.1). El promedio de L22 (674.000 filas por ejecución, mezclando ambos segmentos) implica unas **1,1 M filas por consulta Pyme** (674.000 × 9.300 / 5.700), dentro del rango.
- Total: 37.200 ejecuciones/h × 674.000 filas ≈ 25.100 M filas/h ≈ **6,97 M filas/s**, lo mismo que reporta la BD en L18 (6,9 M filas/s).
- Sin reintentos seguirían siendo 9.300 × 674.000 ≈ **1,74 M filas/s**. El 30-nov (solo Persona: 3.600 × ~285 filas) eran **~285 filas/s**. El segmento Pyme multiplica la lectura por ~6.000 y los reintentos la llevan a ~24.000 veces.
- Con 10,3 consultas/s (37.200/3.600) y tiempos que suben de 2,7 s (L05) a más de 10 s (L13), la Ley de Little (L = λ·W) da entre **28 y más de 100 conexiones ocupadas a la vez**. El pool de 20 por réplica (L12) se agota **porque la BD está saturada**, no al revés.

**Con el diseño de la versión 2.** Se suma solo lo del día y por índice. Como máximo se leen las transferencias de la fecha contable vigente: Pyme hace 2.200 transferencias por cuenta y día hábil. En el peor momento del día son 5.700 consultas/h × 2.200 filas ≈ **3.500 filas/s**, unas **2.000 veces menos** que en L18, y a la JVM llega **una sola fila** por cuenta (el total).

## 5. Qué hace la versión 2 para que no se repita

| Riesgo de la v1 | Medida en la v2 | Dónde se ve |
|---|---|---|
| Leer todo el historial para calcular el tope (L22, L24) | `SELECT COALESCE(SUM(monto), 0) … WHERE cuenta_origen_id = ? AND fecha_contable = ? AND estado = 'COMPLETADA'`. La BD devuelve un número, no filas. | `TransferenciaR2dbcAdapter.consultarMontoAcumuladoDia` |
| Índice solo por `cuenta_origen_id` (L23) | Índice compuesto `idx_transferencia_origen_fecha (cuenta_origen_id, fecha_contable, estado)`. Se verifica automáticamente que el plan de ejecución lo use. | `changelog/001-schema-inicial.yaml`, `RendimientoIT` |
| Filtrar por `LocalDate.now()` en UTC (L24) | La fecha contable se calcula en zona `America/Bogota` con corte a las 20:00, fines de semana y festivos (tabla `festivos`), y se **persiste** en cada transferencia. | `CalculadoraFechaContable`, columna `fecha_contable` |
| Nadie midió el rendimiento con volumen Pyme antes de habilitar el segmento | Prueba automatizada: GET con 50 concurrentes sobre una cuenta con 50.000 transferencias (**p95 ≈ 100–111 ms**, umbral 300 ms) y POST (**p95 ≈ 113–192 ms**, umbral 500 ms). | `./gradlew :infrastructure:rendimientoTest`, `infrastructure/build/reports/rendimiento/resultados.md` |
| Sin observabilidad por solicitud en la API | Log de acceso por solicitud con método, ruta, status, `dur_ms` y cliente (sin datos sensibles), y traza completa de cada 5xx. | `RegistroAccesoFilter`, `GlobalErrorHandler` |
| Reintentos inmediatos en el cliente (L01, L08) | El cliente v2 **no reintenta automáticamente**: el botón se deshabilita mientras procesa y el reintento es manual. Si no cambian los datos, el reintento usa la **misma `Idempotency-Key`**, así que no duplica. Ante un error de red o 5xx informa que el resultado es incierto y recarga los saldos; los 4xx no se reintentan. Así un pico no se multiplica ×4 como en la v1. | Cliente web, decisiones C-05 y C-06 en `DECISIONES.md` |
| Escalar o agrandar el pool como reflejo (L19, L25) | **Recomendación operativa:** alertas por p95 de la API **y** CPU y filas leídas por segundo de la BD; habilitar segmentos de forma gradual (feature flag por porcentaje de clientes) con una prueba de carga previa que use volúmenes reales del segmento. | Operación |

**Evolución si el volumen crece más:** mantener una tabla de acumulados diarios por cuenta (`acumulado_diario(cuenta_id, fecha_contable, total)`) actualizada en la misma transacción de la transferencia, con lo que el GET lee **una fila por cuenta** sin importar cuántas transferencias haya en el día. Queda registrado en `DECISIONES.md` como alternativa considerada.
