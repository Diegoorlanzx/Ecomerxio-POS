-- Versión del catálogo de la caja por negocio: cambia solo cuando cambia algo que la caja muestra (nombre, precio,
-- código de barras, foto, impuesto…), NO con las ventas ni los movimientos de inventario (existencia y costo).
-- La caja guarda su copia con la versión: si no cambió, no vuelve a bajar el catálogo y solo pide las existencias.
-- Tabla aparte (no en store_settings): las copias de seguridad no la incluyen, así que restaurar nunca devuelve
-- una versión vieja; al restaurar, los mismos triggers la suben.
CREATE SEQUENCE catalog_version_seq;

CREATE TABLE catalog_versions (
    tenant_id  BIGINT PRIMARY KEY,
    version    BIGINT      NOT NULL,
    changed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE FUNCTION bump_catalog_version() RETURNS trigger AS $$
DECLARE
    t BIGINT;
BEGIN
    IF TG_OP = 'DELETE' THEN t := OLD.tenant_id; ELSE t := NEW.tenant_id; END IF;
    INSERT INTO catalog_versions (tenant_id, version, changed_at) VALUES (t, nextval('catalog_version_seq'), now())
    ON CONFLICT (tenant_id) DO UPDATE SET version = EXCLUDED.version, changed_at = EXCLUDED.changed_at;
    RETURN NULL;
END
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_products_catalog_version_ins_del AFTER INSERT OR DELETE ON products
    FOR EACH ROW EXECUTE FUNCTION bump_catalog_version();

-- Existencia, reservado, costo y fecha de cambio no cuentan: cambian con cada venta, compra o ajuste.
CREATE TRIGGER trg_products_catalog_version_upd AFTER UPDATE ON products
    FOR EACH ROW
    WHEN ((to_jsonb(OLD) - ARRAY['stock', 'reserved', 'cost', 'last_cost', 'updated_at'])
          IS DISTINCT FROM (to_jsonb(NEW) - ARRAY['stock', 'reserved', 'cost', 'last_cost', 'updated_at']))
    EXECUTE FUNCTION bump_catalog_version();

CREATE TRIGGER trg_presentations_catalog_version AFTER INSERT OR UPDATE OR DELETE ON product_presentations
    FOR EACH ROW EXECUTE FUNCTION bump_catalog_version();

-- Los negocios que ya existen arrancan con una versión.
INSERT INTO catalog_versions (tenant_id, version) SELECT id, nextval('catalog_version_seq') FROM tenants;
