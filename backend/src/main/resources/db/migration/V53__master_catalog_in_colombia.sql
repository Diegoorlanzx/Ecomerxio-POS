-- ¿El producto se vende en Colombia? Para ordenar las búsquedas: primero lo colombiano.
-- Es verdadero para lo que sale de fuentes colombianas (archivo de la base = productos vendidos en Colombia según Open Food Facts,
-- Los Precios, listas, facturas y tiendas) y para todo código 770 (GS1 Colombia). Los productos traídos de Open Food Facts al
-- escanear un código de otro país quedan en falso hasta que una tienda colombiana los use.
ALTER TABLE master_products ADD COLUMN in_colombia BOOLEAN NOT NULL DEFAULT true;
UPDATE master_products SET in_colombia = false WHERE origin = 'OFF_VIVO' AND (barcode IS NULL OR barcode NOT LIKE '770%') AND uses = 0;
