-- Los Precios (losprecios.co): datos abiertos de productos de supermercados en Colombia (API con clave gratuita).
-- Solo se toman nombre, marca, tamaño y código de barras para reconocer productos. Los precios que trae la API se ignoran
-- (decisión del usuario, 30 nov 2026: no se usan precios de referencia).

-- Última vez que se preguntó a Los Precios por un código que no tenía (para no repetir la consulta en cada escaneo).
ALTER TABLE master_misses ADD COLUMN lp_checked_at TIMESTAMPTZ;

INSERT INTO master_jobs (name) VALUES ('LOSPRECIOS_SYNC');
