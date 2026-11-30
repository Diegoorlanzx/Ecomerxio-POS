-- Más fuentes gratis para el catálogo maestro (docs/PLAN_FUENTES_CATALOGO.md, fases 0-8).

-- Fase 0: de dónde salió cada aporte y cada producto.
--   TIENDA (crear producto), FACTURA (factura electrónica del proveedor), IMPORTACION (Excel de la tienda),
--   CATALOGO_ACTUAL (productos que la tienda ya tenía), SUPER_ADMIN (lista o producto cargado a mano),
--   OFF_VIVO (consulta al escanear), OFF_SYNC (actualización semanal), ARCHIVO (archivo de la base).
ALTER TABLE master_contributions ADD COLUMN origin VARCHAR(16) NOT NULL DEFAULT 'TIENDA';
ALTER TABLE master_products ADD COLUMN origin VARCHAR(16);
-- Nombre de la lista o fuente (ej. "Lista Bavaria nov 2026").
ALTER TABLE master_products ADD COLUMN source_label VARCHAR(80);
UPDATE master_products SET origin = CASE WHEN live_lookup THEN 'OFF_VIVO' WHEN source = 'TIENDAS' THEN 'TIENDA' ELSE 'ARCHIVO' END;
-- Un aporte por tienda, código, tipo y origen (la misma tienda puede aportar un código por factura y por importación).
DROP INDEX ux_master_contributions_once;
CREATE UNIQUE INDEX ux_master_contributions_once ON master_contributions (tenant_id, barcode, kind, origin);

-- Puntos que suma un aporte según su origen y si la tienda paga. Se aprueba al llegar a 3 (2 para códigos de licores pendientes).
CREATE TABLE master_source_weights (
    origin       VARCHAR(16) PRIMARY KEY,
    paid_weight  NUMERIC(4, 2) NOT NULL,
    trial_weight NUMERIC(4, 2) NOT NULL
);
INSERT INTO master_source_weights (origin, paid_weight, trial_weight) VALUES
    ('TIENDA', 1.0, 0.5),
    ('FACTURA', 1.5, 1.5),          -- documento oficial del proveedor: vale lo mismo pague o no la tienda
    ('IMPORTACION', 1.0, 0.5),
    ('CATALOGO_ACTUAL', 1.0, 0.5);

-- Fase 8: faltantes priorizados por cuántas tiendas distintas los buscaron.
CREATE TABLE master_miss_tenants (
    barcode   VARCHAR(20) NOT NULL,
    tenant_id BIGINT      NOT NULL REFERENCES tenants (id) ON DELETE CASCADE,
    PRIMARY KEY (barcode, tenant_id)
);

-- Fase 8: cobertura diaria de los escaneos en "Nuevo producto" (encontrado en la base, en Open Food Facts o en ningún lado).
CREATE TABLE master_scan_days (
    day         DATE PRIMARY KEY,
    found_base  INT NOT NULL DEFAULT 0,
    found_off   INT NOT NULL DEFAULT 0,
    not_found   INT NOT NULL DEFAULT 0
);

-- Fases 2, 4 y 5: estado de las tareas de fondo (última corrida, marca de tiempo, encendida o pausada).
CREATE TABLE master_jobs (
    name       VARCHAR(30) PRIMARY KEY,
    enabled    BOOLEAN     NOT NULL DEFAULT true,
    cursor_ts  BIGINT,
    last_run   TIMESTAMPTZ,
    last_note  VARCHAR(300)
);
INSERT INTO master_jobs (name) VALUES ('BACKFILL'), ('OFF_SYNC'), ('OFF_UPLOAD');

-- Fase 5: lo que se subió a Open Food Facts.
CREATE TABLE master_off_uploads (
    barcode     VARCHAR(20) PRIMARY KEY,
    status      VARCHAR(12) NOT NULL,           -- SUBIDO / ERROR / YA_ESTABA
    photo       BOOLEAN     NOT NULL DEFAULT false,
    note        VARCHAR(300),
    uploaded_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Fase 6: fotos que las tiendas aceptaron compartir (reducidas a 400 px). tenant_id solo para límites; no se expone.
CREATE TABLE master_photos (
    id         BIGSERIAL PRIMARY KEY,
    barcode    VARCHAR(20) NOT NULL,
    tenant_id  BIGINT REFERENCES tenants (id) ON DELETE SET NULL,
    data       TEXT        NOT NULL,
    status     VARCHAR(12) NOT NULL DEFAULT 'ACTIVO',    -- ACTIVO / RECHAZADO
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_master_photos_active ON master_photos (barcode) WHERE status = 'ACTIVO';
