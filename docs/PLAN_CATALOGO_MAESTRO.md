# Plan: Catálogo maestro de productos ("crear producto sin llenar todo")

> Estado: **construido el 30 nov 2026** (fases 0 a 8). Ver "Qué quedó hecho" al final.
> Base de partida: `Documents/claude/base-productos-abarrotes/base_tienda_de_barrio_colombia.xlsx`
> (9.892 productos: 9.645 con código de barras real de Open Food Facts / Open Beauty Facts / Open Products Facts,
> 110 licores con código pendiente por escanear y 137 de fruver, carnes y sueltos con código interno).

## Objetivo

Que cualquier tienda cree un producto **escaneando el código o escribiendo parte del nombre** y que el POS llene
solo el nombre, la marca, la categoría, la unidad y la presentación, de modo que la persona **solo tenga que poner el precio**.
Y que la base **crezca sola** con los códigos que agregan las tiendas, sin compartir nunca precios ni datos de la tienda.

## Reglas que no cambian en ninguna fase

1. **Nunca se comparten precios, costos, stock ni el nombre de la tienda.** Del aporte de una tienda solo sale código, nombre, marca, presentación y categoría.
2. **Nunca se inventan códigos de barras.** Lo que no tiene código real queda "pendiente por escanear" o con código interno.
3. **El catálogo maestro es una sugerencia, no una obligación.** La tienda siempre puede escribir lo que quiera y su producto es suyo.
4. **El código que la tienda escanea manda.** Si elige una sugerencia por nombre, se guarda su código, no el de la sugerencia.
5. **Crédito a Open Food Facts visible** en la app (licencia ODbL).
6. **Sin internet** el POS sigue funcionando como hoy (formulario manual); el autollenado es un extra.

## Mapa de fases

| Fase | Nombre | Qué gana la tienda | Depende de |
|---|---|---|---|
| 0 | Preparación y decisiones | — | — |
| 1 | Catálogo maestro como API | (base lista por dentro) | 0 |
| 2 | Crear producto inteligente | Escanea o escribe el nombre → solo pone el precio | 1 |
| 3 | Paquetes iniciales | Fruver, carnes, sueltos y licores de un solo clic | 1 |
| 4 | Aportes de las tiendas | La base aprende sola | 2 |
| 5 | Panel de curaduría (Super Admin) | Base limpia y confiable | 4 |
| 6 | Calidad y actualización | Más presentaciones, fotos, datos frescos | 1 |
| 7 | API para otras apps | Ecomerxio tienda en línea y terceros | 4, 5 |
| 8 | Sin internet (opcional) | Autollenado aunque no haya red | 2 |

Orden recomendado: **0 → 1 → 2 → 3** (lo que más ayuda) → **4 → 5** → 6 → 7 → 8.
Las fases 2 y 3 pueden ir en paralelo una vez exista la 1.

---

## Fase 0 — Preparación y decisiones

**Objetivo:** dejar listo lo que hay que decidir antes de escribir código.

- [ ] Commitear el trabajo pendiente del repo (V46 restaurante y cambios de catálogo sin commit) para que las migraciones nuevas arranquen limpias en **V49**.
- [ ] Revisar a mano las presentaciones de los 110 licores con la lista de un distribuidor.
- [ ] Decidir el texto del crédito: *"Datos de productos: Open Food Facts y colaboradores (ODbL)"* y dónde va (pie de Nuevo producto + Más → Legal).
- [ ] Agregar en los términos: *"Los productos que creas (sin tus precios) ayudan a mejorar el catálogo compartido."* y una casilla en Ajustes para no aportar (por defecto: aportar).
- [ ] Definir los nombres finales de categorías del maestro y cómo se mapean a las categorías de cada tienda.

**Listo cuando:** decisiones escritas en este documento y repo sin cambios pendientes.

---

## Fase 1 — Catálogo maestro como API

**Objetivo:** la base vive dentro del POS, compartida por todas las tiendas, con búsqueda por código y por nombre.

**Base de datos (V49)**
- `master_products`: `id`, `barcode` (único, puede ser nulo), `internal_code` (PLU, para fruver/carnes/sueltos), `name`, `name_search` (sin tildes, minúsculas), `brand`, `quantity` (presentación), `unit` (UNIDAD/LIBRA/ATADO…), `category`, `code_type` (REAL / PENDIENTE / INTERNO), `source` (OFF / OBF / OPF / MANUAL / TIENDAS), `status` (ACTIVO / EN_REVISION / RECHAZADO), `confirmations`, `created_at`, `updated_at`.
- Índices: `barcode`; búsqueda por nombre con `pg_trgm` + `unaccent` (disponibles en Supabase) o, si no, prefijo sobre `name_search`.
- `master_catalog_versions`: qué versión del archivo se cargó y cuándo.

**Carga**
- El archivo de la base va como recurso del backend (CSV ~1,5 MB) con un número de versión.
- `MasterCatalogLoader` al arrancar: si la versión del archivo es mayor que la cargada, inserta/actualiza por código (nunca borra lo aportado por tiendas).

**API (paquete `mastercatalog`)**
- `GET /api/master-catalog/barcode/{code}` → el producto o 404.
- `GET /api/master-catalog/search?q=` → máximo 8 resultados: primero los que empiezan con lo escrito, desde la 3.ª letra también dentro del nombre; cada resultado dice si **ya está en tu tienda** (cruce con los productos del tenant).
- Requiere sesión y permiso de crear productos; límite de consultas por tienda (reusa `RequestGuardFilter`).

**Pruebas**
- Búsqueda por código, por nombre con y sin tildes, orden de resultados, "ya está en tu tienda" sin fugas entre tiendas (sumarlo a `TenantIsolationIT`).

**Listo cuando:** la API responde con los 9.892 productos y las pruebas pasan.

---

## Fase 2 — Crear producto inteligente

**Objetivo:** en **Producto rápido** (caja e Inventario) y en **Nuevo producto**, escanear o escribir el nombre llena todo.

**Flujo**
1. Se escanea o escribe el código → busca en el maestro.
   - Encontrado: llena nombre (marca + nombre + presentación), marca, categoría, unidad. Aviso *"Encontrado en la base de Ecomerxio ✓"*. Cursor en **Precio**.
   - No encontrado: cursor en **Nombre** con *"Escribe el nombre y te ayudamos"*.
2. El campo **Nombre** es buscador: desde la 2.ª letra muestra hasta 8 sugerencias (mouse, dedo y flechas del teclado + Enter).
3. Al elegir una sugerencia: llena los campos y **conserva el código escaneado**.
   - Si la sugerencia tiene otro código real: *"Este producto tiene otro código en la base. ¿Es el mismo producto con código nuevo, o es otra presentación?"*
   - Si está marcada **"Ya está en tu tienda"**: ofrecer *"Agregar este código a ese producto"* o *"Abrir ese producto"* en vez de crear uno repetido.
4. Si la categoría no existe en la tienda, se crea (reusa `CategoryPicker`).
5. Solo el **precio** es obligatorio; costo y stock opcionales.
6. Si no elige sugerencia, guarda lo escrito como hoy.

**Archivos que se tocan (estimado)**
- `frontend/src/pages/inventory/QuickProductModal.tsx`, `ProductForm.tsx`
- Nuevo `frontend/src/components/MasterProductSearch.tsx` (lista de sugerencias reutilizable)
- `frontend/src/pages/pos/PosPage.tsx` (al escanear código desconocido abre el modal con el código)

**Pruebas**
- En navegador con la tienda demo: escanear un código de la base (p. ej. Atún Van Camps) → solo pide precio; escanear un código desconocido, escribir "tapa azul", elegir Antioqueño → se guarda con el código escaneado; elegir algo que ya existe → no se duplica.
- Funciona en celular (390 px) y con lector de código.

**Listo cuando:** crear un producto de la base toma un escaneo + el precio.

---

## Fase 3 — Paquetes iniciales

**Objetivo:** lo que no tiene código de barras (fruver, carnes, sueltos) y los licores se agregan en bloque.

- Botón **"Agregar productos comunes"** en Inventario y paso opcional en el asistente de primer ingreso.
- Paquetes: Frutas (30), Verduras (30), Carnes (33), Sueltos (44), Licores (110). Se puede desmarcar producto por producto.
- Se crean con su código interno (PLU) o "pendiente por escanear", su unidad (libra, atado, unidad) y su categoría.
- **Tabla rápida de precios** al final: una fila por producto, solo el precio, con Tab para pasar al siguiente. Lo que quede sin precio se crea **inactivo** para que no se venda en $0.
- Los paquetes se muestran según el tipo de negocio (p. ej. restaurante no ve "Cigarrillos sueltos"; fruver ve primero frutas y verduras).
- Los códigos internos encajan con la báscula (PLU) — revisar con la auditoría de báscula pendiente (libra = 500 g).

**Listo cuando:** una tienda nueva queda con fruver, carnes y sueltos en menos de 5 minutos.

---

## Fase 4 — Aportes de las tiendas (la base aprende)

**Objetivo:** cada código nuevo que guarda una tienda mejora la base de todos.

**Base de datos (V50)**
- `master_contributions`: `barcode`, `name`, `brand`, `quantity`, `unit`, `category`, `tenant_id` (solo para contar tiendas distintas; **nunca se expone**), `matched_master_id`, `created_at`.

**Reglas**
1. Al crear un producto con código que **no** está en el maestro → se guarda un aporte (si la tienda no desactivó aportar).
2. El producto queda en el maestro como **EN_REVISION**: lo ve solo la tienda que lo creó.
3. **Aprobación automática** cuando **3 tiendas distintas** registran el mismo código con nombres parecidos (similitud ≥ 0,6). Se elige el nombre más completo (con marca y presentación).
4. **Licores pendientes:** si una tienda escanea un código y elige por nombre una fila "pendiente por escanear", ese código queda como candidato para esa fila; con 2 tiendas que coincidan se vuelve código real.
5. **Correcciones:** si 3 tiendas cambian el nombre de un producto del maestro de la misma forma, se propone la corrección en el panel (Fase 5); no se aplica sola.
6. **Límites anti-abuso:** máximo 200 aportes por tienda al día; tiendas en prueba aportan, pero cuentan como media confirmación.
7. Nunca se guarda precio, costo ni stock.

**Pruebas**
- Aprobación por 3 tiendas, no aprobación con nombres distintos, que una tienda no vea lo EN_REVISION de otra, que no se filtren precios.

**Listo cuando:** un código nuevo pasa solo al maestro después de 3 tiendas.

---

## Fase 5 — Panel de curaduría (Super Admin)

**Objetivo:** poder revisar y limpiar la base a mano cuando haga falta.

- Pestaña **Catálogo maestro** en Super Admin:
  - Cola **En revisión** con aprobar / rechazar / editar.
  - **Conflictos**: mismo código con nombres muy distintos; mismo nombre con varios códigos.
  - **Correcciones propuestas** por las tiendas.
  - Buscar, editar y fusionar productos repetidos.
- **Métricas**: % de productos creados que se autollenaron, códigos escaneados que no estaban (los más pedidos primero → qué falta), aportes por día, productos aprobados.
- Todo cambio queda en auditoría.

**Listo cuando:** se puede ver qué falta en la base y corregirla sin tocar la base de datos a mano.

---

## Fase 6 — Calidad y actualización

**Objetivo:** que la base sea cada vez más completa.

- **Actualización periódica** desde Open Food Facts (mensual): un script baja los productos de Colombia y genera una nueva versión del archivo; el loader de la Fase 1 la aplica sin borrar lo aportado por tiendas.
- **Presentaciones**: completar la cantidad (500 g, 1 L) que falta en la mitad de los productos, priorizando los más escaneados.
- **Fotos**: usar la foto del producto de Open Food Facts cuando exista (respetando su licencia CC-BY-SA) como foto sugerida.
- **Mejorar la clasificación** de los ~2.500 productos en "Otros", empezando por los más usados.
- **Devolver a Open Food Facts** los códigos colombianos aprobados (opcional; refuerza el cumplimiento de la licencia y mejora la fuente).

---

## Fase 7 — API para otras apps

**Objetivo:** que la tienda en línea de Ecomerxio y, si se decide, terceros usen el catálogo.

- Separar `mastercatalog` como servicio (o módulo con llaves de API) sin rehacer la Fase 1.
- Llaves de API por cliente, límites por llave, documentación.
- Ecomerxio tienda en línea: crear producto con el mismo buscador.
- **Licencia:** si la API se abre al público o se vende, la base combinada (Open Food Facts + aportes) se publica con licencia ODbL; lo propio es el servicio, la API y la marca.

---

## Fase 8 — Sin internet (opcional)

**Objetivo:** autollenado aunque no haya red.

- Guardar en IndexedDB una copia reducida (los ~3.000 productos más usados en Colombia o los de las categorías de la tienda, < 1 MB), actualizada al tener red.
- Si no está en la copia, el formulario queda manual como hoy.

---

## Riesgos y cómo se manejan

| Riesgo | Manejo |
|---|---|
| Datos malos de Open Food Facts (nombres cortos, sin presentación) | Se muestran como sugerencia editable; métricas y curaduría en Fase 5 |
| Tiendas que llenan la base con basura | Aprobación por 3 tiendas, límites diarios, panel de rechazo |
| Duplicar productos en la tienda | Marca "Ya está en tu tienda" y opción de agregar el código al existente |
| Filtrar datos de una tienda a otra | Solo campos de producto; pruebas de aislamiento; nunca precios |
| Licencia ODbL | Crédito visible; publicar la base combinada con ODbL si se abre al público |
| Peso de la base en el servidor | ~10.000 filas, insignificante para Postgres |

## Cómo medimos que funcionó

- % de productos nuevos creados con autollenado (meta: > 60 % en tiendas de abarrotes).
- Tiempo promedio para crear un producto (meta: < 15 segundos).
- Códigos escaneados que no estaban en la base (debe bajar mes a mes).
- Productos aprobados por aportes de tiendas por mes.

---

## Qué quedó hecho (30 nov 2026)

| Fase | Hecho | Dónde |
|---|---|---|
| 0 | Trabajo pendiente commiteado (36b8a86). Crédito ODbL en la ventana de crear producto, en Productos comunes y en Ajustes. Interruptor "Ayudar a completar la base de productos" (por defecto encendido) con la explicación de qué se comparte. | `settings/ModulesService`, `pages/admin/BusinessPage.tsx` |
| 1 | V49 (`master_products`, `master_contributions`, `master_misses`, `master_events`, `master_api_keys`, `store_settings.share_catalog`). Archivo `master-catalog/catalogo_maestro.csv` (9.892 filas, versión 1) que se carga al arrancar solo si la versión es nueva. API `/api/master-catalog/code/{código}`, `/search`, `/category`. | paquete `mastercatalog` |
| 2 | Producto rápido y Nuevo producto: el código busca en la base; el Nombre es buscador con sugerencias; conserva el código escaneado; pregunta "mismo producto u otra presentación"; avisa "Ya está en tu tienda"; crea la categoría; foto sugerida. | `components/MasterAssist.tsx`, `QuickProductModal.tsx`, `ProductForm.tsx` |
| 3 | "Productos comunes" (Inventario y asistente de primer ingreso): Frutas, Verduras, Carnes, Sueltos, Cigarrillos, Licores; sugeridos según el tipo de negocio; tabla rápida de precios; sin precio = inactivo. Código corto = SKU y PLU. | `MasterPacksService`, `StarterPacksModal.tsx` |
| 4 | Aportes sin precios; EN_REVISION visible solo para quien aportó; aprobación con 3 puntos (tienda que paga o de cortesía = 1, en prueba = 0,5) y nombres parecidos (≥ 0,6); licores pendientes con 2 puntos; código alterno; correcciones; tope 200 aportes/día. | `MasterContributionService` |
| 5 | Super Admin de Ecomerxio → "Catálogo POS": resumen (% autollenado, faltantes más escaneados), en revisión, correcciones, conflictos/fusión, buscar y editar, llaves de API. | POS: `MasterCatalogPlatformController`; Ecomerxio: `PosCatalogAdminController`, `pages/superadmin/PosCatalogo.tsx` |
| 6 | Scripts para regenerar la base (`scripts/catalogo_maestro/1..5`), subir la versión y desplegar; fotos sugeridas desde Open Food Facts (solo de sus servidores de imágenes, máx. 400 KB, crédito CC BY-SA). | `MasterPhotoService` |
| 7 | API pública (y sugerencias en el formulario de productos de la tienda en línea de Ecomerxio) `/api/public/catalog/v1/barcode/{código}` y `/search?q=` con `X-Api-Key` (solo hash guardado, tope diario), respuesta con crédito y licencia ODbL. | `MasterCatalogPublicController` |
| 8 | Copia del catálogo en IndexedDB (se revisa una vez al día al abrir Inventario); sin internet la búsqueda usa la copia. | `lib/masterCatalog.ts` |

**Actualización mensual (Fase 6):** correr en orden `1_bajar_open_food_facts.py`, `2_bajar_aseo_y_hogar.py`, `3_listas_manuales.py`, `4_armar_base.py` y `5_generar_recurso_pos.py <csv> <versión+1>`; commitear y desplegar. Lo aportado por tiendas no se pisa.

**Pendiente (fuera del código):**
- Revisar las presentaciones de los 110 licores con un distribuidor.
- Agregar a los términos, en la próxima versión de los documentos legales, el párrafo del catálogo compartido (hoy está explicado junto al interruptor).
- Devolver a Open Food Facts los códigos aprobados (requiere cuenta en Open Food Facts; opcional).
- Ecomerxio tienda en línea: el formulario de productos ya sugiere por nombre y por código (`ProductSuggestController`); para encenderlo hay que crear una llave en Super Admin → Catálogo POS → API pública y ponerla en la variable `POS_CATALOG_API_KEY` del backend de Ecomerxio (junto a `POS_PLATFORM_URL`).

## Consulta en vivo a Open Food Facts (30 nov 2026, V50)

Cuando una tienda escanea un código que no está en la base, el servidor pregunta en ese momento a Open Food Facts, Open Beauty Facts y Open Products Facts (las tres a la vez, 5 s máx.). Si aparece, se clasifica con las mismas reglas de la base (`MasterCategorizer`, espejo de `4_armar_base.py`) y se guarda como ACTIVO (`live_lookup = true`, `dataset_key = B:código`): la siguiente tienda lo encuentra sin preguntar. Si no aparece, no se vuelve a preguntar por ese código en 7 días (`master_misses.off_checked_at`). Tope global de 80 consultas por minuto (Open Food Facts permite 100). También aplica a la API pública. Se apaga con `app.master-catalog.off-lookup-enabled=false`. El Super Admin ve cuántos llegaron así (`fromOpenFoodFactsLive`).
