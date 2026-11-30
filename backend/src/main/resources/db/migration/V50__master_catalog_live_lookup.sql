-- Consulta en vivo a Open Food Facts cuando un código no está en el catálogo maestro (docs/PLAN_CATALOGO_MAESTRO.md).

-- Productos que llegaron así (para medirlo en el Super Admin).
ALTER TABLE master_products ADD COLUMN live_lookup BOOLEAN NOT NULL DEFAULT false;

-- Última vez que se preguntó a Open Food Facts por un código que NO tenía: no se repite la consulta en unos días.
ALTER TABLE master_misses ADD COLUMN off_checked_at TIMESTAMPTZ;
