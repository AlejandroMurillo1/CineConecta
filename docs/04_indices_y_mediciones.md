# CineConecta — Índices y mediciones de rendimiento

Documento consolidado de experimentos de índices y planes de ejecución.

---

## 1. PostgreSQL 17 — Módulo `billing` (Persona 2)

Script reproducible: [`db/demos/postgres/04_index_experiment.sql`](../db/demos/postgres/04_index_experiment.sql)  
Entorno medido: contenedor `postgres:17` (`docker-compose.yaml`), esquema aislado `exp_billing` con **100.000 suscripciones** (20.000 cuentas × 5 períodos escalonados) y **100.000 pagos** tras ejecutar `ANALYZE`.

### 1.1 Tamaño de tablas e índices

| Tabla | Filas | Tamaño tabla | Índices sin secundarios (solo PK) | Total sin secundarios | Índices con secundarios | Total con secundarios |
|---|---:|---:|---:|---:|---:|---:|
| `plans` | 3 | 8.192 bytes | 16 kB | 24 kB | 16 kB | 24 kB |
| `subscriptions` | 100.000 | 5.888 kB | 3.080 kB | 8.992 kB | 6.880 kB | 12 MB |
| `payments` | 100.000 | 6.592 kB | 2.208 kB | 8.824 kB | 5.152 kB | 11 MB |

### 1.2 Experimento Q1 — Suscripción vigente e historial por cuenta (`ix_subscriptions_account_starts`)

Consulta medida:
```sql
EXPLAIN (ANALYZE, BUFFERS)
SELECT s.subscriptionid, s.planid, s.startsat, s.endsat
FROM exp_billing.subscriptions s
WHERE s.accountid = 15432
ORDER BY s.startsat DESC;
```

| Métrica | Antes (sin índice) | Después (`ix_exp_sub_account_starts`) | Mejora |
|---|---|---|---|
| Operador principal | `Seq Scan on subscriptions s` (99.995 descartadas) | `Bitmap Index Scan` + `Bitmap Heap Scan` | Elimina barrido completo |
| Buffers (`shared`) | `hit=736` | `hit=5 read=3` (8 bloques) | **~92× menos bloques** |
| Tiempo de ejecución | `5.127 ms` | `0.050 ms` | **~102× más rápido** |

### 1.3 Experimento Q2 — Ingresos por plan en ventana de 7 días (`ix_payments_paidat` + `ix_subscriptions_plan`)

Consulta medida (2.113 pagos coincidentes de 100.000):
```sql
EXPLAIN (ANALYZE, BUFFERS)
SELECT pl.planid, pl.name, COUNT(pay.paymentid), COALESCE(SUM(pay.amount), 0)
FROM exp_billing.plans pl
JOIN exp_billing.subscriptions sub ON sub.planid = pl.planid
JOIN exp_billing.payments pay ON pay.subscriptionid = sub.subscriptionid
WHERE pay.paidat >= TIMESTAMPTZ '2025-03-10 00:00:00+00'
  AND pay.paidat <  TIMESTAMPTZ '2025-03-17 00:00:00+00'
GROUP BY pl.planid, pl.name
ORDER BY pl.planid;
```

| Métrica | Antes (sin índices) | Después (`ix_exp_pay_paidat`) | Mejora |
|---|---|---|---|
| Acceso a `payments` | `Seq Scan on payments pay` (97.887 descartadas, `6.661 ms`, `hit=824`) | `Bitmap Index Scan` + `Bitmap Heap Scan` (`0.483 ms`, `hit=335 read=3`) | **~13,8× más rápido en filtro de pagos** |
| Buffers totales | `shared hit=1561` | `shared hit=1072 read=3` | **~31 % menos bloques totales** |
| Tiempo total de consulta | `20.651 ms` | `10.401 ms` | **~2× más rápido end-to-end** |

### 1.4 Evidencias transaccionales y de concurrencia (PostgreSQL 17)

- **Atomicidad y trigger diferido (`db/demos/postgres/03_demo_tx_rollback.sql`):**
  - Caso A (`ROLLBACK` antes de insertar en `payments`): conteo permanece 5 → 5.
  - Caso B (`COMMIT` sin fila en `payments`): el trigger `tg_subscription_requires_payment` (`fn_subscription_requires_payment()`) rechaza el `COMMIT` con `ERROR: La suscripción 8 no tiene un pago registrado` (`SQLSTATE 23514`), dejando 0 registros parciales (5 → 5).
- **Concurrencia (`BillingTransactionIT` y `db/demos/postgres/02_demo_concurrency.sql`):**
  - Dos hilos simultáneos sobre la misma cuenta: con `pg_advisory_xact_lock` uno confirma y el segundo recibe `ActiveSubscriptionAlreadyExistsException`; sin advisory lock la restricción `ex_subscriptions_no_overlap` (`EXCLUDE USING gist`) rechaza el segundo con `SQLSTATE 23P01` (`ConcurrentSubscriptionException`). En ambos casos queda exactamente 1 suscripción y 1 pago.

---

## 2. MongoDB — Catálogo (Persona 3)

### 2.1 Datos y método

Medición del 29 de noviembre de 2026 con MongoDB **8.3.17** en Docker. Se generaron **20.000 documentos** con `03_volume_catalog.js` en la base aislada `cineconecta_p3_medicion_20261129`. De ellos, 16.945 estaban publicados. La colección ocupó **34.992.760 bytes** de datos lógicos y **3.395.584 bytes** de almacenamiento según `stats()`.

Se siguió la sección 9.3 de [la guía de datos de prueba](05_datos_de_prueba.md#93-contents-p3). Ambas consultas solicitan la primera página de 20 contenidos publicados con clasificación de hasta 12 años y ordenan por año descendente e ID ascendente. Q3 filtra por género `Drama` y Q4 por tipo `SERIES`. Se ejecutó `explain("executionStats")` tres veces con el índice evaluado oculto y tres con el índice habilitado. Los demás índices siguieron disponibles.

### 2.2 Resultados

| Consulta | Índice evaluado | Plan sin → con el índice (etapas principales) | Documentos revisados | Claves revisadas | Mediana sin → con |
|---|---|---|---:|---:|---:|
| Q3 · género Drama | `ix_contents_status_genres_age` | `SORT` sobre `IXSCAN(ix_contents_status_audio_age)` → `SORT` sobre `IXSCAN(ix_contents_status_genres_age)` | 11.731 → 1.338 | 15.183 → 1.338 | 45 → 8 ms |
| Q4 · tipo Series | `ix_contents_status_type_age` | `SORT` sobre `IXSCAN(ix_contents_status_genres_age)` → `SORT` sobre `IXSCAN(ix_contents_status_type_age)` | 11.731 → 3.080 | 22.220 → 3.080 | 48 → 17 ms |

Ambas consultas devolvieron 20 resultados en todas las corridas. Los tiempos se tomaron de `executionTimeMillis`.

| Consulta | Tres corridas sin el índice (ms) | Tres corridas con el índice (ms) |
|---|---|---|
| Q3 · género | 61, 45, 42 | 8, 8, 8 |
| Q4 · tipo | 50, 48, 47 | 18, 17, 16 |

### 2.3 Interpretación

Al ocultar cada índice, MongoDB aprovechó otro índice con `status` como primer campo. Con el índice específico, Q3 revisó **88,6 % menos documentos** y Q4 **73,7 % menos**. Ambas consultas conservaron la etapa `SORT` porque los índices evaluados no incluyen el orden por año e ID.

---

## 3. MongoDB — Pipeline de consumo (Persona 4)

### 3.1 Datos y método

Medición del 28 de noviembre de 2026 con MongoDB **8.3.17** en Docker. Se usó una base local separada, `cineconecta_p4_medicion_20261128`, con **195.992 sesiones sintéticas**, **3.400 perfiles** y **150 títulos de catálogo**. La colección `playback_sessions` ocupó **61.308.601 bytes** de datos lógicos y **3.973.120 bytes** de almacenamiento al consultar `stats()`.

Se reutilizaron `03_volume_catalog.js` y `02_synthetic_sessions.js`. Para la base aislada, se generaron perfiles de prueba numerados del 1 al 3.400, dos por cuenta, con clasificaciones 7, 13 y 18. Cada perfil recibió cinco períodos de 30 días desde el 1 de junio de 2026, con planes 1 a 3 alternados por cuenta y período. Las sesiones generadas cubrieron del 1 de junio al 28 de octubre de 2026.

Se siguió la sección 9.4 de [la guía de datos de prueba](05_datos_de_prueba.md#94-playback_sessions-p4). Se corrió `explain("executionStats")` tres veces por condición. Primero se ocultó el índice de interés y luego se volvió a habilitar. Los demás índices y los datos se mantuvieron iguales. Además de las lecturas de la guía, se midieron las dos agregaciones completas que usa la aplicación.

### 3.2 Resultados

Q5 usó el perfil 49 de la cuenta 25, con 80 sesiones. Q6 filtró las sesiones iniciadas en octubre de 2026, hora de Colombia, desde `2026-10-01T05:00:00Z` inclusive hasta `2026-11-01T05:00:00Z` exclusivo.

| Consulta | Índice evaluado | Plan sin → con el índice | Documentos revisados sin → con | Claves revisadas sin → con | Resultados en ambos casos | Mediana sin → con |
|---|---|---|---:|---:|---:|---:|
| Q5 · lectura del perfil | `ix_sessions_profile_started` | `IXSCAN(ix_sessions_started)` → `IXSCAN(ix_sessions_profile_started)` | 195.992 → 80 | 195.992 → 80 | 80 sesiones | 328 → 0 ms |
| Q5 · agregación «Continuar viendo» | `ix_sessions_profile_started` | `GROUP` sobre `IXSCAN(ix_sessions_started)` → `GROUP` sobre `IXSCAN(ix_sessions_profile_started)` | 195.992 → 80 | 195.992 → 80 | 48 títulos o episodios antes del filtro de aplicación | 361 → 1 ms |
| Q6 · lectura por fecha | `ix_sessions_started` | `COLLSCAN` → `IXSCAN(ix_sessions_started)` | 195.992 → 36.425 | 0 → 36.425 | 36.425 sesiones | 124 → 62 ms |
| Q6 · agregación de consumo | `ix_sessions_started` | Dos etapas `GROUP` sobre `COLLSCAN` → dos etapas `GROUP` sobre `IXSCAN(ix_sessions_started)` | 195.992 → 36.425 | 0 → 36.425 | 9 grupos por plan y tipo | 110 → 87 ms |

Se omitió `FETCH` en la tabla para facilitar la lectura. Los tiempos de las lecturas vienen de `executionTimeMillis`. Los de las agregaciones son estimaciones de MongoDB para la última etapa (`executionTimeMillisEstimate`). Un valor de 0 ms está por debajo de la resolución en milisegundos de la medición.

| Consulta | Tres corridas sin índice (ms) | Tres corridas con índice (ms) |
|---|---|---|
| Q5 · lectura | 328, 324, 414 | 1, 0, 0 |
| Q5 · agregación | 307, 361, 385 | 0, 1, 2 |
| Q6 · lectura | 124, 127, 118 | 66, 62, 57 |
| Q6 · agregación | 110, 109, 112 | 94, 84, 87 |

### 3.3 Interpretación

Al ocultar el índice compuesto de Q5, MongoDB eligió recorrer `ix_sessions_started` para mantener el orden por fecha. Por eso el plan observado fue `IXSCAN` incluso sin el índice evaluado, pero tuvo que revisar toda la colección. Con el índice compuesto pudo buscar directamente las 80 sesiones del perfil, sin un `SORT` separado en el plan de lectura.

En Q6, el índice por fecha redujo los documentos revisados en **81,4 %**. En la agregación todavía hay que sumar segundos vistos y contar los perfiles distintos dentro del mes. Eso explica por qué la reducción del tiempo de la agregación completa fue menor que la reducción de documentos leídos.
