# CineConecta — Adecuación de MongoDB al caso

> **Entregable del 10 %**, junto con el modelo de datos de MongoDB y el catálogo de objetos de la base relacional.
>
> Es la versión en Markdown de la sección 1 de [`CineConecta-Entregable1.pdf`](CineConecta-Entregable1.pdf), revisada contra el código de `develop` el 29 de noviembre de 2026. El resto del entregable está en:
>
> | Parte | Documento |
> |---|---|
> | Modelo de datos de MongoDB (colecciones, campos, validadores, índices y ejemplos) | [`data-model.md`](data-model.md), sección 2 |
> | Catálogo de objetos de PostgreSQL | [`02_catalogo_objetos_postgres.md`](02_catalogo_objetos_postgres.md) |
> | Integración entre bases y matriz de fallos (detalle) | [`03_integracion_y_fallos.md`](03_integracion_y_fallos.md) |
> | Mediciones de índices en ambos motores | [`04_indices_y_mediciones.md`](04_indices_y_mediciones.md) |

## Contexto

CineConecta ofrece acceso por suscripción a películas, series y documentales. La empresa ya administra cuentas, perfiles, planes, suscripciones y pagos en una base relacional. Ahora quiere integrar un catálogo flexible y el registro de la actividad de visualización de cada perfil, que será la base del futuro módulo de recomendación.

La solución usa **persistencia políglota**: PostgreSQL conserva el modelo relacional suministrado, y MongoDB guarda el catálogo, las listas, la actividad y los administradores.

La aplicación es un monolito modular en Spring Boot (Spring Modulith). Cada módulo es dueño de sus datos y solo se comunica con los demás por interfaces públicas:
- `accounts` y `billing` trabajan sobre PostgreSQL;
- `catalog`, `viewing` y `backoffice` trabajan sobre MongoDB;
- `reporting` combina ambas bases a través de las APIs de los otros módulos.

---

## 1. Qué datos van en cada base

| Base | Datos | Por qué ahí |
|---|---|---|
| **PostgreSQL**: fuente de verdad de clientes y dinero | Cuentas, perfiles, planes, suscripciones y pagos. | Lo exige el enunciado y es el modelo suministrado. Son datos fuertemente relacionados (cuenta → perfiles, cuenta → suscripciones → pago) con reglas que el motor garantiza: unicidad, llaves foráneas, `CHECK` y una restricción de exclusión que impide períodos superpuestos. El pago y la suscripción se registran en una sola transacción ACID, también frente a compras simultáneas para la misma cuenta. |
| **MongoDB** | Catálogo de contenidos (con temporadas y episodios), "Mi lista", sesiones de reproducción y administradores. | El catálogo es polimórfico (cada tipo tiene datos propios) y la empresa prevé agregarle características. Una serie se lee completa, con sus temporadas y episodios, al abrirla. Las sesiones crecen sin límite, se escriben mucho y se consultan agregadas, para los informes y para la futura recomendación. El enunciado exige que los administradores vivan en MongoDB, independientes de las cuentas de clientes. |

---

## 2. Ventajas de MongoDB para CineConecta

| Ventaja | Cómo se aprovecha en el proyecto |
|---|---|
| **Documentos polimórficos** | Película, serie y documental conviven en la colección `contents`: los metadatos comunes van en la raíz y los propios de cada tipo en el subdocumento `contentDetails`. En un modelo relacional harían falta una tabla por tipo (o columnas nulas) y uniones para leer un contenido completo. |
| **Evolución del esquema** | Agregar una característica al catálogo es agregar un campo, sin migraciones que bloqueen la tabla. El campo `schemaVersion` permite convivir con documentos de versiones anteriores, y el validador no prohíbe campos adicionales (no usa `additionalProperties: false`). |
| **Datos embebidos** | Las temporadas y los episodios viven dentro de la serie, así que "abrir una serie" es una lectura por clave, sin uniones. Su tamaño queda muy por debajo del límite de 16 MB por documento. |
| **Arreglos nativos e índices multikey** | Géneros, países, idiomas, reparto y dirección son arreglos dentro del contenido. Los filtros por género o idioma usan índices multikey; en un modelo relacional serían tablas intermedias con uniones. |
| **Escritura intensiva y agregación** | Cada sesión de reproducción es un documento independiente que solo se agrega. El informe de consumo y "Continuar viendo" se calculan con el pipeline de agregación (`$match`, `$group`, `$sort`) sobre índices diseñados para esas consultas. La misma colección es la base de la analítica y del futuro módulo de recomendación. |
| **Validación flexible** | `$jsonSchema` valida los datos obligatorios de cada tipo y, en las series, según su estado: un borrador puede estar incompleto y una serie publicada no. |

---

## 3. Limitaciones y cómo se manejan

| Limitación | Cómo la maneja el diseño |
|---|---|
| **No hay transacciones entre PostgreSQL y MongoDB.** | Ninguna operación escribe en las dos bases. La compra solo escribe en PostgreSQL; iniciar una reproducción lee PostgreSQL y escribe solo en MongoDB. No se depende de que una transacción relacional revierta escrituras en MongoDB. |
| **No hay llaves foráneas en MongoDB ni entre bases.** | Las referencias van en una sola dirección (de MongoDB a PostgreSQL) y la aplicación las verifica antes de escribir (verificación V1, sección 4). Los contenidos nunca se borran, solo se retiran, así que una referencia a un contenido nunca queda colgando. |
| **Un índice único no compara elementos dentro de un mismo documento.** | La aplicación valida al crear o editar que los números de temporada y de episodio no se repitan dentro de una serie. El identificador de episodio es un UUID que genera la aplicación y nunca se reutiliza. El índice `ix_contents_episode_id` (parcial) sirve para encontrar un episodio y **no es único a propósito**: en un índice multikey, una temporada sin episodios aporta una clave nula, y dos series en borrador con temporadas vacías chocarían aunque ningún `episodeId` se repitiera. |
| **`$jsonSchema` no compara un documento con su versión anterior.** | La aplicación controla que el tipo de un contenido no cambie, las transiciones de estado y que un contenido retirado no se edite. Las ediciones simultáneas se detectan con control optimista (campo `version`). |
| **La búsqueda por título es un "contiene"** (expresión regular), que no aprovecha un índice por rangos. | Se combina con filtros de igualdad indexados (estado, tipo, género, idioma) y deja el rango de clasificación al final del índice (regla ESR). Así se reducen los documentos que hay que revisar. |
| **Desnormalizar duplica datos.** | Solo se copian fotos inmutables del momento de iniciar una sesión: tipo, duración y plan vigente. Registran un hecho histórico, así que no pueden quedar inconsistentes, y permiten calcular los informes sin consultar el catálogo ni PostgreSQL por cada sesión. |
| **Tipos numéricos ambiguos** (entero de 32 o 64 bits, doble). | El validador exige `int` en los identificadores que vienen de PostgreSQL, en las duraciones y en las posiciones, y la aplicación usa `Integer` de Java. Así las comparaciones entre bases no fallan por el tipo. |

---

## 4. Integración entre las dos bases

| Identificador | Nace en | Aparece en MongoDB | Cómo se verifica |
|---|---|---|---|
| `accountId` | `accounts` | `playback_sessions` | Se toma del usuario autenticado, nunca de un parámetro. |
| `profileId` | `profiles` | `_id` de `my_lists`; `playback_sessions` | Verificación V1 en PostgreSQL antes de escribir. |
| `planIdAtStart` | `subscriptions` | `playback_sessions` | Se lee de la suscripción vigente en el instante de iniciar la sesión. |
| `contentId` | `contents` | `my_lists`; `playback_sessions` | Se resuelve contra `contents`; nunca se borra ni se reutiliza. |
| `episodeId` | `contents.contentDetails.seasons.episodes` | `playback_sessions` | Se resuelve contra `contents`. |

**Verificación V1**, antes de buscar, agregar a "Mi lista" o iniciar una reproducción:
1. **En PostgreSQL:** el perfil está activo y pertenece a la cuenta autenticada, y la cuenta tiene una suscripción vigente. La vigencia (`startsAt <= ahora < endsAt`) la evalúa la aplicación desde JPA con su propio reloj (`SubscriptionApi`). La vista `v_current_subscription` muestra la misma información, pero es auxiliar: sirve para consultas manuales y la demostración.
2. **En MongoDB:** el contenido está publicado y su clasificación no supera la del perfil.

**Si una base no está disponible**, la aplicación lo detecta en 5 segundos como máximo y responde **503 "Servicio no disponible"**, con una página que dice qué parte del servicio está afectada y sin mostrar detalles internos:
- **Si cae PostgreSQL**, se rechazan el login de clientes, las compras y las reproducciones, porque no se pueden verificar la suscripción ni el perfil. Los administradores pueden seguir gestionando el catálogo, que vive en MongoDB.
- **Si cae MongoDB**, siguen funcionando el registro, la gestión de perfiles y la contratación. Quedan fuera de servicio el catálogo, la reproducción y el login de administradores.

**Si una operación se interrumpe**, la compra no deja registros parciales: un trigger diferido rechaza, al confirmar la transacción, cualquier suscripción sin su pago. Una sesión de reproducción interrumpida queda abierta, y un proceso del sistema la cierra con su última posición conocida.

El detalle de cada caso, la configuración y cómo demostrarlo están en [`03_integracion_y_fallos.md`](03_integracion_y_fallos.md).
