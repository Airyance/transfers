# Riesgos técnicos de la solución — Transferencias v2

**Escala.** Probabilidad: Alta / Media / Baja. Impacto: Crítico (dinero, seguridad o caída total) / Alto / Medio / Bajo.
**Nivel** = combinación de ambos: 🔴 atender antes de producción · 🟠 planificar · 🟢 vigilar.

## Matriz resumen

| ID | Riesgo | Probabilidad | Impacto | Nivel |
|---|---|---|---|---|
| R-01 | Festivos desactualizados para el año siguiente | Alta | Alto | 🔴 |
| R-02 | Diferencias de comportamiento entre H2 y PostgreSQL | Media | Alto | 🔴 |
| R-03 | Servicio expuesto sin la pasarela (`X-Cliente-Id` suplantable) | Baja | Crítico | 🔴 |
| R-04 | Reintentos agresivos del cliente (repetición del incidente de la v1) | Baja | Alto | 🟢 |
| R-05 | Contención de bloqueos en cuentas Pyme muy activas | Media | Medio | 🟠 |
| R-06 | Crecimiento sin límite de la tabla `idempotencia` | Alta | Medio | 🟠 |
| R-07 | Pool R2DBC con tamaño por defecto ante el pico real | Media | Medio | 🟠 |
| R-08 | Pantalla abierta 30 min con fecha contable y tope desactualizados | Baja | Medio | 🟢 |
| R-09 | Regresión de rendimiento por cambios en índice o consulta | Baja | Alto | 🟢 |
| R-10 | Fuga de datos sensibles en logs o respuestas | Baja | Alto | 🟢 |
| R-11 | Tiempo de espera de bloqueo o interbloqueo que termina en 500 | Baja | Medio | 🟢 |
| R-12 | Caché de festivos sirve un dato viejo tras cargar un festivo | Baja | Medio | 🟢 |
| R-13 | Reloj del servidor desfasado cerca del corte de las 20:00 | Baja | Medio | 🟢 |
| R-14 | Desviación de versión: Spring Boot 4 frente a Boot 3 del enunciado | Media | Medio | 🟢 |
| R-15 | Pérdida de datos por base en memoria | Alta en local / N.A. en producción | Crítico si se usa en producción | 🟢 (solo local) |

---

## Detalle

### R-01 Festivos desactualizados — 🔴
- **Descripción:** La tabla `festivos` solo tiene los festivos del periodo del enunciado (hasta 2027-01-11). Desde ahí, cualquier festivo posterior se trataría como día hábil: fecha contable incorrecta y tope calculado sobre el día equivocado.
- **Probabilidad:** Alta (ocurre con certeza si nadie carga el calendario siguiente). **Impacto:** Alto (imputación contable errónea).
- **Mitigación aplicada:** Festivos en tabla (no en código), cargados por un changeset de Liquibase; la regla está aislada y probada en `CalculadoraFechaContable`.
- **Mitigación pendiente:** Proceso anual (changeset nuevo o servicio de calendario oficial) y una alerta o verificación de arranque que falle si no hay festivos para los próximos 12 meses.

### R-02 Diferencias entre H2 y PostgreSQL — 🔴
- **Descripción:** Las pruebas corren sobre H2 en `MODE=PostgreSQL`. En PostgreSQL pueden variar `SELECT ... FOR UPDATE`, el manejo de `timestamp with time zone`, los planes de ejecución, los mensajes de violación de restricciones y la sintaxis de `dropPrimaryKey` (requiere el nombre de la restricción).
- **Probabilidad:** Media. **Impacto:** Alto (las garantías de concurrencia dependen de la BD).
- **Mitigación aplicada:** SQL estándar y explícito (`DatabaseClient`), migraciones Liquibase portables y pruebas de concurrencia contra una BD real (H2).
- **Mitigación pendiente:** Ejecutar la suite de integración y `rendimientoTest` contra PostgreSQL con Testcontainers antes de producción; revisar la migración 004 para PostgreSQL (nombre de la PK original).

### R-03 Servicio expuesto sin la pasarela — 🔴
- **Descripción:** El servicio confía en `X-Cliente-Id` (supuesto S-09). Si se pudiera llamar sin pasar por la pasarela, cualquiera podría operar como otro cliente.
- **Probabilidad:** Baja (depende de la red). **Impacto:** Crítico.
- **Mitigación aplicada:** Validación de titularidad de origen y destino en cada transferencia; el GET exige que la ruta coincida con el encabezado.
- **Mitigación pendiente:** Política de red que solo admita tráfico desde la pasarela (o mTLS), o validación de un token firmado (JWT) en el servicio.

### R-04 Reintentos agresivos del cliente — 🟢
- **Descripción:** La lección del incidente: reintentos inmediatos multiplican ×4 la carga (L01, L17). Si el front de la v2 repite ese patrón, un pico puede saturar la BD.
- **Probabilidad:** Baja, por lo aplicado en el cliente. **Impacto:** Alto.
- **Mitigación aplicada:**
  - Servidor: el GET responde con p95 ≈ 100–111 ms con 50 concurrentes y el POST es idempotente, así que un reintento con la misma clave no duplica.
  - Cliente (C-05, C-06): **sin reintentos automáticos**; botón deshabilitado mientras procesa; el reintento manual sin cambiar los datos reutiliza la misma `Idempotency-Key`; ante un resultado incierto (sin red o 5xx) se informa y se recargan los saldos.
- **Mitigación pendiente:** Si se agregan reintentos automáticos en el futuro: máximo 1 o 2, con backoff exponencial y jitter, solo ante errores de red o 5xx.

### R-05 Contención de bloqueos en cuentas Pyme — 🟠
- **Descripción:** El bloqueo pesimista serializa las transferencias de una misma cuenta. Una cuenta Pyme con 2.200 transferencias por día hábil y ráfagas simultáneas hace cola.
- **Probabilidad:** Media. **Impacto:** Medio (latencia, no inconsistencia).
- **Mitigación aplicada:** Se bloquean solo dos filas (origen y destino), en orden fijo y por muy poco tiempo. Medido: p95 ≈ 113–148 ms con 50 POST simultáneos sobre la **misma** cuenta (umbral 500 ms). `LOCK_TIMEOUT=10000`.
- **Mitigación pendiente:** Métrica de tiempo de espera de bloqueo; si crece, tabla de acumulados diarios para acortar la transacción.

### R-06 Crecimiento de la tabla `idempotencia` — 🟠
- **Descripción:** Cada transferencia deja un registro que nunca se borra (supuesto S-03).
- **Probabilidad:** Alta. **Impacto:** Medio (almacenamiento y consultas más lentas con el tiempo).
- **Mitigación aplicada:** Búsqueda por PK `(idempotency_key, cliente_id)`; el registro es pequeño (comprobante en JSON).
- **Mitigación pendiente:** TTL (por ejemplo 24–72 h, acordado con el canal) y un job de limpieza por `creado_en_utc` con índice.

### R-07 Tamaño del pool R2DBC — 🟠
- **Descripción:** Se usa el pool por defecto. En el incidente, el pool agotado fue un síntoma visible (L12).
- **Probabilidad:** Media. **Impacto:** Medio.
- **Mitigación aplicada:** Consultas cortas (suma por índice, bloqueo de dos filas) que liberan conexiones rápido.
- **Mitigación pendiente:** Dimensionar el pool con la Ley de Little (λ × tiempo medio de consulta) y la capacidad real de la BD; exponer métricas del pool. **No** agrandarlo como reflejo ante la latencia (lección de L25).

### R-08 Datos desactualizados con la pantalla abierta 30 minutos — 🟢
- **Descripción:** La pantalla puede quedar abierta hasta 30 min (sección 6). Si cruza las 20:00 o cambia el día, la `fechaContable` y el `topeDisponible` mostrados ya no son vigentes.
- **Probabilidad:** Baja, por lo aplicado en el cliente. **Impacto:** Medio (expectativa errónea del cliente, no error contable).
- **Mitigación aplicada:**
  - Servidor: recalcula la fecha contable y el tope en cada POST (es la fuente de verdad) y el comprobante devuelve la fecha contable realmente aplicada.
  - Cliente (C-07): muestra la fecha contable de saldos y topes; recarga las cuentas después de cada transferencia, al volver a la pestaña (datos de más de 1 minuto) y a las 20:00 de Colombia.
- **Mitigación pendiente:** El cliente calcula la hora del corte asumiendo que Colombia está en UTC-5 fijo (no tiene horario de verano). Si eso cambiara, el servidor debería informar la hora del próximo corte. Mientras tanto, el servidor sigue siendo la fuente de verdad en cada POST.

### R-09 Regresión de rendimiento — 🟢
- **Descripción:** Eliminar o cambiar el índice `idx_transferencia_origen_fecha`, o volver a traer el historial a memoria, reproduciría el incidente.
- **Probabilidad:** Baja. **Impacto:** Alto.
- **Mitigación aplicada:** `RendimientoIT` verifica que el plan de ejecución use el índice y que el p95 cumpla los umbrales con 50.000 transferencias; la guía de extensión lo advierte.
- **Mitigación pendiente:** Ejecutar `rendimientoTest` en el pipeline de CI.

### R-10 Fuga de datos sensibles — 🟢
- **Descripción:** Número completo de cuenta, saldos o montos en logs o respuestas.
- **Probabilidad:** Baja. **Impacto:** Alto.
- **Mitigación aplicada:**
  - Los DTOs solo exponen el número enmascarado.
  - El log de acceso no registra cuerpos ni cuentas y sanea los valores del cliente.
  - Los errores usan mensajes genéricos y los 5xx no exponen trazas al cliente.
  - `Cache-Control: no-store` en toda la API (D-16b): el navegador no guarda saldos en caché.
  - Cliente (C-10): nada en `localStorage` ni `sessionStorage`, `autocomplete="off"` en monto y descripción, y `X-Cliente-Id` solo hacia `/api/`.
- **Mitigación pendiente:** Revisión de logs en code review y un escaneo automático de patrones de 12 dígitos en los logs de pruebas.

### R-11 Espera de bloqueo o interbloqueo que termina en 500 — 🟢
- **Descripción:** Si una transacción supera `LOCK_TIMEOUT`, el cliente recibe 500.
- **Probabilidad:** Baja. **Impacto:** Medio.
- **Mitigación aplicada:** Bloqueo en orden fijo por id (sin interbloqueos entre transferencias cruzadas, probado en `TransfersConcurrenciaIT`) y transacciones cortas.
- **Mitigación pendiente:** Traducir el timeout de bloqueo a 503 con `Retry-After` para que el cliente reintente con la misma clave.

### R-12 Caché de festivos desactualizada — 🟢
- **Descripción:** Los festivos se guardan en caché en memoria (`transfers.festivos.cache-ttl`, 1 h). Un festivo cargado en caliente tarda hasta 1 h en aplicarse en cada réplica.
- **Probabilidad:** Baja (los festivos se cargan con antelación). **Impacto:** Medio.
- **Mitigación aplicada:** TTL configurable; los errores y los resultados vacíos no se guardan en caché.
- **Mitigación pendiente:** Cargar festivos con al menos un día de antelación o reiniciar las réplicas tras la carga.

### R-13 Reloj del servidor desfasado — 🟢
- **Descripción:** Una transferencia a las 19:59:50 con un reloj adelantado se imputaría al día siguiente.
- **Probabilidad:** Baja. **Impacto:** Medio.
- **Mitigación aplicada:** Todo el cálculo usa un único `Clock` inyectado (UTC → America/Bogota), lo que también permite probar el corte de forma determinista.
- **Mitigación pendiente:** Sincronización NTP vigilada en la infraestructura.

### R-14 Spring Boot 4 frente a Boot 3 — 🟢
- **Descripción:** El enunciado pide Boot 3; se usó Boot 4.1.3 porque Spring Initializr ya no ofrece la línea 3, cuyo soporte OSS terminó (D-01).
- **Probabilidad:** Media (de ser observado). **Impacto:** Medio.
- **Mitigación aplicada:** Decisión documentada; el modelo de programación (WebFlux, R2DBC, reactivo) es el pedido.
- **Mitigación pendiente:** Si fuera obligatorio, volver a 3.5.x cambiando los imports de Jackson 3 y de los autoconfiguradores de test.

### R-15 Base de datos en memoria — 🟢 (solo local)
- **Descripción:** H2 en memoria pierde los datos al reiniciar.
- **Probabilidad:** Alta en local; no aplica en producción si se usa un motor persistente. **Impacto:** Crítico si se desplegara así.
- **Mitigación aplicada:** Migraciones reproducibles; la URL se configura por propiedades.
- **Mitigación pendiente:** Perfil de producción con PostgreSQL (ver R-02).
