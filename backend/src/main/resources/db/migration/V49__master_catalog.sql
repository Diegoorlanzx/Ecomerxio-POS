-- Catálogo maestro de productos (docs/PLAN_CATALOGO_MAESTRO.md).
-- Es COMPARTIDO por todas las tiendas: no tiene tenant_id ni precios. Sirve para autollenar "Nuevo producto"
-- al escanear un código o al escribir el nombre, y para los paquetes iniciales (fruver, carnes, sueltos, licores).

CREATE TABLE master_products (
    id              BIGSERIAL PRIMARY KEY,
    -- Código de barras real (EAN-8/12/13/14). Nulo en licores pendientes y en productos con código interno.
    barcode         VARCHAR(20),
    -- Código corto (PLU) de fruver, carnes y sueltos: también sirve para la báscula.
    internal_code   VARCHAR(10),
    -- REAL / PENDIENTE (falta escanear el código) / INTERNO (PLU)
    code_type       VARCHAR(12)  NOT NULL,
    name            VARCHAR(200) NOT NULL,
    -- Nombre listo para la caja: nombre + marca + presentación.
    display_name    VARCHAR(200) NOT NULL,
    -- display_name en minúsculas y sin tildes, para buscar.
    name_search     VARCHAR(400) NOT NULL,
    brand           VARCHAR(100),
    quantity        VARCHAR(60),
    unit            VARCHAR(12)  NOT NULL DEFAULT 'UNIDAD',
    -- "Lácteos" o "Licores: Cervezas" (categoría: subcategoría).
    category        VARCHAR(80),
    -- OFF / OBF / OPF (Open Food/Beauty/Products Facts), MANUAL (listas propias) o TIENDAS (aportes)
    source          VARCHAR(12)  NOT NULL,
    -- ACTIVO (lo ven todos) / EN_REVISION (solo lo ve la tienda que lo aportó) / RECHAZADO
    status          VARCHAR(12)  NOT NULL DEFAULT 'ACTIVO',
    -- Tienda que lo aportó primero (solo para EN_REVISION; nunca se muestra).
    owner_tenant_id BIGINT REFERENCES tenants (id) ON DELETE SET NULL,
    photo_url       VARCHAR(400),
    -- Cuántas veces una tienda creó su producto a partir de esta fila (para priorizar curaduría y la copia sin internet).
    uses            INT          NOT NULL DEFAULT 0,
    -- Cuántas tiendas distintas confirmaron un aporte EN_REVISION con nombre parecido.
    confirmations   INT          NOT NULL DEFAULT 0,
    -- Clave de la fila en el archivo cargado: permite actualizar sin duplicar ni tocar lo que aportaron las tiendas.
    dataset_key     VARCHAR(220),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_master_products_barcode ON master_products (barcode) WHERE barcode IS NOT NULL AND status <> 'RECHAZADO';
CREATE UNIQUE INDEX ux_master_products_dataset_key ON master_products (dataset_key) WHERE dataset_key IS NOT NULL;
CREATE INDEX ix_master_products_internal ON master_products (internal_code) WHERE internal_code IS NOT NULL;
CREATE INDEX ix_master_products_name ON master_products (name_search varchar_pattern_ops);
CREATE INDEX ix_master_products_status ON master_products (status, category);

-- Versión del archivo cargado (backend/src/main/resources/master-catalog/catalogo_maestro.csv).
CREATE TABLE master_catalog_versions (
    version    INT PRIMARY KEY,
    rows       INT         NOT NULL,
    loaded_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Aportes de las tiendas: SOLO datos del producto (nunca precio, costo, stock ni datos de la tienda).
-- tenant_id sirve únicamente para contar tiendas distintas y aplicar límites; no se expone.
CREATE TABLE master_contributions (
    id          BIGSERIAL PRIMARY KEY,
    tenant_id   BIGINT       NOT NULL REFERENCES tenants (id) ON DELETE CASCADE,
    product_id  BIGINT,
    barcode     VARCHAR(20)  NOT NULL,
    -- NUEVO (código que no estaba) / CODIGO_PENDIENTE (código para un licor pendiente)
    -- / CODIGO_ALTERNO (mismo producto con otro código) / CORRECCION (la tienda cambió el nombre)
    kind        VARCHAR(16)  NOT NULL,
    master_id   BIGINT REFERENCES master_products (id) ON DELETE SET NULL,
    name        VARCHAR(200) NOT NULL,
    name_search VARCHAR(400) NOT NULL,
    brand       VARCHAR(100),
    quantity    VARCHAR(60),
    unit        VARCHAR(12),
    category    VARCHAR(80),
    -- PENDIENTE / APLICADO / RECHAZADO
    status      VARCHAR(12)  NOT NULL DEFAULT 'PENDIENTE',
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_master_contributions_once ON master_contributions (tenant_id, barcode, kind);
CREATE INDEX ix_master_contributions_barcode ON master_contributions (barcode, status);
CREATE INDEX ix_master_contributions_tenant_day ON master_contributions (tenant_id, created_at);

-- Códigos que alguien escaneó en "Nuevo producto" y NO estaban: lo más pedido primero = lo que falta en la base.
CREATE TABLE master_misses (
    barcode    VARCHAR(20) PRIMARY KEY,
    misses     INT         NOT NULL DEFAULT 1,
    first_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Cómo se creó cada producto desde la ventana de crear producto: AUTOLLENADO (del maestro) o MANUAL.
-- Para medir la meta (> 60 % autollenado). Sin datos del producto, solo el conteo.
CREATE TABLE master_events (
    id         BIGSERIAL PRIMARY KEY,
    tenant_id  BIGINT      NOT NULL REFERENCES tenants (id) ON DELETE CASCADE,
    kind       VARCHAR(12) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_master_events_day ON master_events (created_at);

-- Llaves de la API pública del catálogo (Fase 7). Solo se guarda el hash.
CREATE TABLE master_api_keys (
    id          BIGSERIAL PRIMARY KEY,
    name        VARCHAR(80)  NOT NULL,
    key_hash    VARCHAR(64)  NOT NULL UNIQUE,
    key_prefix  VARCHAR(12)  NOT NULL,
    daily_limit INT          NOT NULL DEFAULT 5000,
    active      BOOLEAN      NOT NULL DEFAULT true,
    last_used_at TIMESTAMPTZ,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- La tienda decide si sus productos nuevos (sin precios) ayudan al catálogo compartido. Por defecto sí.
ALTER TABLE store_settings ADD COLUMN share_catalog BOOLEAN NOT NULL DEFAULT true;
