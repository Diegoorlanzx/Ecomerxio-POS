# Plan: más productos para el catálogo maestro, gratis

> Estado: **construido el 30 nov 2026** (fases 0 a 8; la 7 es gestión con plantillas). Ver "Qué quedó hecho" al final. Sigue a `PLAN_CATALOGO_MAESTRO.md` (fases 0-8 + consulta en vivo a Open Food Facts, V50).

## Objetivo

Que el catálogo maestro reconozca **la gran mayoría de lo que se escanea en una tienda colombiana** (meta: 85 % de los escaneos de
productos empacados encontrados), usando **solo fuentes gratuitas y legales**.

## Reglas que no cambian

1. **Gratis y legal:** nada de APIs de pago ni de copiar páginas de supermercados (Éxito, D1, Rappi…), que lo prohíben en sus términos.
2. **Nunca precios, costos, proveedor ni datos de la tienda** en la base compartida: solo código, nombre, marca, presentación, unidad y categoría.
3. **Nunca inventar códigos.** Todo código nuevo pasa la validación del dígito de control (EAN-8/13, UPC-A, GTIN-14).
4. **Cada fuente queda registrada** (de dónde salió cada producto), para medirla y poder quitarla si sale mala.
5. **La tienda decide:** el interruptor "Ayudar a completar la base de productos" aplica a todo lo que salga de ella.

## Fuentes y cuánto aportan

| Fuente | Costo | Qué trae | Calidad | Fase |
|---|---|---|---|---|
| Facturas electrónicas de proveedores (XML) | Gratis (ya llegan al POS) | Código GTIN + descripción del proveedor | Alta: documento oficial | 1 |
| Catálogos que importan las tiendas (Excel) y sus productos actuales | Gratis | Código + nombre + marca + categoría | Media (lo escribe la tienda) | 2 |
| Listas de distribuidores y fabricantes (Excel) | Gratis (se piden) | Código + nombre + presentación | Alta | 3 |
| Open Food Facts por nombre + actualización automática | Gratis (ODbL) | Todo el mundo, prioriza Colombia | Media | 4 |
| Devolver a Open Food Facts | Gratis | Hace crecer la fuente para todos | — | 5 |
| Fotos de las tiendas | Gratis (con permiso) | Foto del producto | Media | 6 |
| GS1 Colombia (LOGYCA), fabricantes | Por negociar | Registro oficial de códigos 770 | Máxima | 7 |

## Mapa de fases

| Fase | Nombre | Depende de |
|---|---|---|
| 0 | Base común: validación, origen y cola de candidatos | — |
| 1 | Facturas electrónicas de proveedores | 0 |
| 2 | Catálogos de las tiendas (importados y actuales) | 0 |
| 3 | Importar listas en el Super Admin + crear uno por uno | 0 |
| 4 | Open Food Facts completo: por nombre y actualización automática | 0 |
| 5 | Devolver a Open Food Facts | 3, 4 |
| 6 | Fotos compartidas por las tiendas | 0 |
| 7 | Fuentes institucionales (gestión, sin código) | — |
| 8 | Calidad y tablero de cobertura | 1-4 |

Orden recomendado: **0 → 1 → 3 → 2 → 4 → 8**, luego 6 y 5. La 7 se gestiona en paralelo (correos/reuniones).

---

## Fase 0 — Base común

**Objetivo:** que todas las fuentes entren por el mismo camino y con las mismas protecciones.

- `MasterText.validGtin(code)`: valida el dígito de control (descarta códigos mal escritos o internos de la tienda, que empiezan por 2).
- Nueva columna `master_contributions.origin`: `TIENDA` (crear producto), `FACTURA`, `IMPORTACION`, `CATALOGO_ACTUAL`, `SUPER_ADMIN`.
- Nueva columna `master_products.origin` con el mismo valor para lo que se crea (además de `source`).
- Pesos de aprobación por origen (configurables en una tabla `master_source_weights`):
  - `FACTURA` = 1,5 puntos (documento oficial del proveedor) · tienda que paga = 1 · tienda en prueba = 0,5 · `SUPER_ADMIN` = aprobación directa.
- Normalizar la descripción antes de guardarla: quitar códigos internos del proveedor ("REF 12345", "COD."), unidades repetidas, mayúsculas sostenidas → formato de la base (`MasterCategorizer.displayName`).
- Pruebas: dígito de control, normalización, pesos por origen.

**Listo cuando:** cualquier fuente puede entregar "código + nombre + marca + presentación + categoría + origen" y la base decide igual.

---

## Fase 1 — Facturas electrónicas de proveedores

**Objetivo:** cada factura que la tienda importa en Compras → Facturas de proveedores alimenta la base (sin precios).

- Al **confirmar** la importación de una factura (`SupplierInvoiceService`), por cada línea con `StandardItemIdentification` (GTIN) válido:
  - si el código no está en la base → aporte `NUEVO` con origen `FACTURA` y la descripción normalizada;
  - si el código está en la base como `PENDIENTE` por nombre parecido (licores) → aporte `CODIGO_PENDIENTE`;
  - si ya está → nada (o `CORRECCION` si el nombre es muy distinto).
- Se usa también el nombre con el que la tienda **emparejó** la línea (si la tienda corrigió el nombre al importar, ese nombre vale más que la descripción del proveedor).
- Con 2 facturas de tiendas distintas (3 puntos) el producto queda activo.
- Lo que nunca sale: precio, costo, IVA, proveedor, NIT, número de factura.
- Respeta el interruptor de la tienda.
- Pruebas: factura con 3 líneas (una nueva, una existente, una sin GTIN), privacidad, aprobación con dos tiendas.

**Listo cuando:** importar una factura de un mayorista agrega sus productos a la base en revisión, y con una segunda tienda quedan activos.

---

## Fase 2 — Catálogos de las tiendas

**Objetivo:** aprovechar los productos que las tiendas ya tienen y los que importan desde Excel.

- **Importación de Excel/CSV del POS** (`ProductCsvService`): cada fila nueva con código de barras válido → aporte con origen `IMPORTACION`.
- **Productos actuales** (una sola vez, tarea de fondo): recorrer los productos activos con código de barras de las tiendas que tienen el
  interruptor encendido → aportes con origen `CATALOGO_ACTUAL`. Por lotes, de noche, sin bloquear el servidor.
- Tope por tienda (para que una tienda con 5.000 productos mal nombrados no llene la cola): máx. 2.000 aportes por importación y se
  descartan nombres de menos de 3 letras o solo números.
- Pruebas: importación con códigos válidos e inválidos, tope, interruptor apagado.

**Listo cuando:** una tienda que sube su Excel de 800 productos deja hasta 800 candidatos en la base, y los que coinciden con otras tiendas quedan activos.

---

## Fase 3 — Importar listas en el Super Admin + crear uno por uno

**Objetivo:** cargar de una vez listas de distribuidores y fabricantes, y crear productos sueltos.

- Super Admin → Catálogo POS → **Importar a la base**: Excel o CSV con columnas `codigo; nombre; marca; presentacion; categoria; unidad`
  (plantilla descargable; acepta el formato de exportación del POS y la base que armamos).
  - Vista previa antes de guardar: nuevos, ya existentes (con cambios propuestos), códigos inválidos, duplicados en el archivo.
  - Opción "Reemplazar nombres existentes" apagada por defecto.
  - Entra como ACTIVO con origen `SUPER_ADMIN` y la fuente que se escriba (ej. "Lista Bavaria nov 2026").
- **Nuevo producto en la base** (formulario uno a uno), con atajo desde "Lo más escaneado que NO está" → un clic abre el formulario con el código.
- **Llenar licores pendientes**: en la lista de un distribuidor, los nombres parecidos a una fila PENDIENTE proponen el código para esa fila.
- Pruebas: archivo con 500 filas, inválidos, duplicados, vista previa sin guardar, auditoría.

**Listo cuando:** subir la lista de un distribuidor agrega sus productos en un solo paso, con revisión previa.

**Cómo conseguir listas gratis:** pedírselas a los distribuidores que visitan las tiendas (casi todos tienen su portafolio en Excel con EAN), a los
mayoristas (Makro, PriceSmart, centrales de abasto, autoservicios mayoristas) y a las licoreras departamentales. Plantilla de correo en la Fase 7.

---

## Fase 4 — Open Food Facts completo

**Objetivo:** sacarle todo a Open Food Facts sin trabajo manual.

- **Búsqueda por nombre de respaldo:** en el campo Nombre, si la base de Ecomerxio trae menos de 3 sugerencias, se pregunta a Open Food Facts
  (servicio de búsqueda search.openfoodfacts.org), **primero los vendidos en Colombia** y luego Latinoamérica. Se marcan "de Open Food Facts" en la
  lista; al elegirlo, se guarda en la base como la consulta por código.
- **Actualización automática:** una tarea del servidor, cada semana, baja los productos de Colombia creados o modificados en Open Food Facts desde la
  última vez (orden por fecha de modificación) y los mete con las reglas de la base. Reemplaza correr los scripts a mano.
- **Más países cercanos:** productos de Open Food Facts vendidos en Venezuela, Ecuador, Perú, Panamá y México que tengan código 770 o nombre
  en español entran como candidatos (muchos importados se venden igual aquí).
- Respeta los topes de Open Food Facts (100 lecturas/min, 10 búsquedas/min) y se identifica con un User-Agent propio.
- Pruebas: búsqueda simulada, tarea semanal con datos simulados, topes.

**Listo cuando:** la base se actualiza sola cada semana y el buscador por nombre encuentra también lo que solo está en Open Food Facts.

---

## Fase 5 — Devolver a Open Food Facts

**Objetivo:** que lo que aprenden las tiendas de Ecomerxio también mejore Open Food Facts (crece la fuente gratis para todos y cumple con el
espíritu de la licencia ODbL).

- Cuenta gratuita de Ecomerxio en Open Food Facts (la crea el usuario; la clave va en una variable del servidor).
- Cada semana se suben a Open Food Facts los productos **aprobados** que no están allá: código, nombre, marca, cantidad, país = Colombia
  (API de escritura gratuita). Nunca nada de las tiendas.
- Con la Fase 6, también las fotos que las tiendas aceptaron compartir.
- Registro de lo subido y botón para pausarlo.

**Listo cuando:** los productos aprobados en Ecomerxio aparecen en Open Food Facts con país Colombia.

---

## Fase 6 — Fotos compartidas por las tiendas

**Objetivo:** fotos para los productos que no tienen.

- Cuando una tienda pone foto a un producto cuyo código está en la base **sin foto**, se le pregunta una vez: "¿Compartir esta foto con la base
  de productos? (sin datos de tu tienda)". Si acepta, la foto queda como foto sugerida del catálogo (licencia CC BY-SA, que es la de Open Food Facts).
- Se guarda en el almacenamiento de archivos (Cloudflare R2 cuando esté activo), reducida a 400 px.
- El Super Admin puede quitar fotos malas.

---

## Fase 7 — Fuentes institucionales (gestión, sin código)

- **GS1 Colombia (LOGYCA):** pedir condiciones de acceso a "Verified by GS1" / su catálogo para un software de punto de venta. Es el registro
  oficial de los códigos 770.
- **Fabricantes grandes** (Nutresa, Alpina, Postobón, Bavaria, Colombina, Quala, Grupo Familia, Colgate): pedir el portafolio con EAN para
  "que sus productos se reconozcan solos en miles de tiendas de barrio". Les conviene: su producto queda bien escrito y con foto.
- **Licoreras departamentales** (FLA, Industria Licorera de Caldas, Empresa de Licores de Cundinamarca…): lista de presentaciones con EAN.
- Entregable: plantillas de correo y una carta corta de Ecomerxio (en `docs/ventas/`).

---

## Fase 8 — Calidad y tablero de cobertura

- **Cobertura:** % de escaneos de "Nuevo producto" que se encontraron (base + Open Food Facts), por semana y por categoría. Meta 85 %.
- **Por fuente:** cuántos productos aportó cada una, cuántos se aprobaron, cuántos se corrigieron o rechazaron (para apagar fuentes malas).
- **Limpieza:** fusión de repetidos sugerida automáticamente (mismo nombre y marca con códigos distintos → ¿presentaciones o repetidos?),
  nombres en mayúsculas o con basura del proveedor.
- **Faltantes priorizados:** los códigos más escaneados que siguen sin encontrarse, con cuántas tiendas los buscaron.

---

## Riesgos

| Riesgo | Manejo |
|---|---|
| Descripciones de factura feas ("ATUN LOM AG 160GR VC") | Normalización + gana el nombre que la tienda corrigió + corrección en el panel |
| Una tienda o lista con datos malos | Pesos por origen, topes, vista previa, rechazo por fuente |
| Privacidad (proveedor, precios) | Solo se toman código y descripción; pruebas que lo verifican |
| Límites de Open Food Facts | Topes en el servidor y User-Agent propio |
| Licencias | Open Food Facts ODbL/CC BY-SA con crédito; listas de terceros solo con permiso de quien las entrega |

---

## Qué quedó hecho (30 nov 2026, V51)

| Fase | Hecho | Dónde |
|---|---|---|
| 0 | `MasterText.validGtin` (dígito de control, rechaza prefijos 2 y repetidos), `cleanName`, `usefulName`; columnas `origin`/`source_label`; tabla `master_source_weights` (FACTURA 1,5 · TIENDA/IMPORTACION/CATALOGO_ACTUAL 1 pagando, 0,5 en prueba); todas las fuentes entran por `MasterContributionService.contribute` | backend `mastercatalog` |
| 1 | Al confirmar una factura electrónica del proveedor, cada línea con GTIN aporta (después del commit, en su propia transacción); vale el nombre del producto con el que la tienda emparejó la línea | `SupplierInvoiceService` → `recordInvoice` |
| 2 | Excel importado por la tienda (`ProductCsvService`) y tarea nocturna BACKFILL con los productos que ya tenían las tiendas (respeta el interruptor) | `recordProducts`, `MasterJobsService.backfill` |
| 3 | Super Admin → Importar lista (Excel/CSV, vista previa, repetidos, inválidos, completa licores pendientes con la coincidencia más clara) y "Nuevo producto en la base" (también desde faltantes) | `MasterImportService`; Ecomerxio `PosCatalogo.tsx` |
| 4 | Buscador por nombre completa con Open Food Facts (Colombia y luego vecinos) cuando la base trae menos de 3; tarea semanal OFF_SYNC (Colombia + 770 en vecinos, desde la última marca de tiempo) | `MasterOffSearchService`, `MasterJobsService.sync` |
| 5 | Tarea semanal OFF_UPLOAD: sube a Open Food Facts lo aprobado en Ecomerxio que allá no está (con la foto compartida). Necesita `OFF_USER` y `OFF_PASSWORD` en el POS | `MasterJobsService.upload`, `MasterOffClient.write/uploadFront` |
| 6 | Si la tienda sube su propia foto y la base no tiene foto de ese código, se le pregunta una vez si la comparte (400 px JPEG); el Super Admin las revisa y quita | `MasterPhotoService.share`, `ProductForm.tsx`, pestaña Fotos |
| 7 | Plantillas de correo y WhatsApp | `docs/ventas/correos_fuentes_catalogo.md` |
| 8 | Cobertura semanal de escaneos (meta 85 %), productos y aportes por fuente, faltantes con número de tiendas, arreglo de nombres en mayúsculas | `master_scan_days`, `master_miss_tenants`, Resumen del Super Admin |

**Tareas automáticas** (Super Admin → Catálogo POS → Tareas automáticas): BACKFILL cada noche 2:15, OFF_SYNC y OFF_UPLOAD los domingos
4:00 y 5:00 (hora Colombia). Se pueden pausar o correr a mano (corren en segundo plano).

**Lo que depende del usuario:** crear la cuenta gratuita de Ecomerxio en Open Food Facts y poner `OFF_USER` / `OFF_PASSWORD` en Render
(servicio del POS); enviar los correos de la Fase 7; cargar las listas que lleguen.

## Los Precios (losprecios.co) — 30 nov 2026, V52

Datos abiertos colombianos (licencia de la API: uso libre, también comercial; las imágenes NO). Se consulta:
- **Al escanear**, después de Open Food Facts, si el código no está (`LosPreciosService.lookupAndSave`, 14 días sin repetir).
- **Cada domingo 3:00**, la tarea LOSPRECIOS_SYNC recorre los catálogos de sus tiendas (D1, Ara, Carulla…) y agrega los ítems con código que falten.

**Solo nombre, marca, tamaño y código.** Los precios que trae la API **no se guardan ni se muestran** (decisión del usuario: no usar precios de
referencia). Máximo 1 consulta por segundo (lo respeta `LosPreciosClient`). Necesita la clave gratuita que da el autor por el formulario de
contacto de losprecios.co → variable `LOSPRECIOS_API_KEY` del POS en Render. Sin clave no hace nada.
