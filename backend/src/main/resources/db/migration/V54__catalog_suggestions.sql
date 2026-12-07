-- La tienda decide si al registrar un producto el catálogo maestro le sugiere nombre, código y marca. Por defecto sí.
ALTER TABLE store_settings ADD COLUMN catalog_suggestions BOOLEAN NOT NULL DEFAULT true;
