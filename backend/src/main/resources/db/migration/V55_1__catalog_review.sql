-- Productos que salieron del catálogo maestro (autollenado o paquetes iniciales): la tienda debe revisarlos.
-- NULL = lo creó la tienda; PENDIENTE = vino del catálogo y nadie lo ha revisado; REVISADO = la tienda ya lo revisó.
ALTER TABLE products ADD COLUMN catalog_review VARCHAR(12);

-- Productos creados antes de esta marca: su código está en el catálogo Y conservan el nombre o la categoría que el
-- catálogo les puso. Un producto con un código del catálogo pero con nombre y categoría propios de la tienda no se marca.
UPDATE products p SET catalog_review = 'PENDIENTE'
WHERE p.catalog_review IS NULL
  AND EXISTS (
    SELECT 1
    FROM master_products m
    WHERE (m.barcode IN (SELECT pp.barcode FROM product_presentations pp WHERE pp.product_id = p.id AND pp.barcode IS NOT NULL)
           OR m.internal_code = p.sku)
      AND (lower(trim(m.display_name)) = lower(trim(p.name))
           OR EXISTS (
             SELECT 1
             FROM categories c LEFT JOIN categories pc ON pc.id = c.parent_id
             WHERE c.id = p.category_id
               AND lower(m.category) = lower(CASE WHEN pc.id IS NULL THEN c.name ELSE pc.name || ': ' || c.name END))));

-- Código de barras propio de la tienda (lo que no trae código de fábrica): se maneja en la Hoja de códigos y se puede
-- cambiar ahí. Los códigos internos generados (299 + 10 dígitos) también cuentan como propios aunque no tengan la marca.
ALTER TABLE products ADD COLUMN custom_barcode BOOLEAN NOT NULL DEFAULT false;

CREATE INDEX ix_products_catalog_review ON products (tenant_id, catalog_review) WHERE catalog_review IS NOT NULL;
