-- Restaurante: plano visual de mesas y cuenta cobrada por el mesero que se entrega a la caja.

-- Posición de cada mesa en el plano de su salón, en porcentaje del ancho/alto (0-100). NULL = aún sin ubicar
-- (el plano la acomoda sola en una cuadrícula hasta que alguien la mueva).
ALTER TABLE dining_tables ADD COLUMN pos_x NUMERIC(6,2);
ALTER TABLE dining_tables ADD COLUMN pos_y NUMERIC(6,2);
-- Forma con la que se dibuja: CUADRADA, REDONDA o LARGA (rectangular, para grupos).
ALTER TABLE dining_tables ADD COLUMN shape VARCHAR(12) NOT NULL DEFAULT 'CUADRADA';

-- El mesero cobra en la mesa y entrega a la caja: cómo pagó el cliente, con cuánto, la propina y una nota.
-- La caja confirma el cobro con estos datos ya puestos (la venta solo se cierra en la caja, con su turno).
ALTER TABLE sales ADD COLUMN handoff_at TIMESTAMPTZ;
ALTER TABLE sales ADD COLUMN handoff_by VARCHAR(120);
ALTER TABLE sales ADD COLUMN handoff_method VARCHAR(30);
ALTER TABLE sales ADD COLUMN handoff_received NUMERIC(14,2);
ALTER TABLE sales ADD COLUMN handoff_total NUMERIC(14,2);
ALTER TABLE sales ADD COLUMN handoff_tip NUMERIC(14,2);
ALTER TABLE sales ADD COLUMN handoff_tip_method VARCHAR(30);
ALTER TABLE sales ADD COLUMN handoff_reference VARCHAR(80);
ALTER TABLE sales ADD COLUMN handoff_note VARCHAR(200);
