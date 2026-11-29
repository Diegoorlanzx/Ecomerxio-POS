-- Empleados con PIN fijo que sirve en cualquier equipo del negocio.

-- Tope de empleados activos: 15 en todos los planes (decisión del 29 nov 2026). El Super Admin lo puede cambiar.
UPDATE plans SET max_users = 15, updated_at = now();

-- Código del negocio: el empleado lo escribe UNA vez en un equipo nuevo y desde ahí entra con su nombre y su PIN.
-- Se genera la primera vez que el dueño abre Empleados. Va sin guiones y en mayúsculas.
ALTER TABLE tenants ADD COLUMN staff_code VARCHAR(12);
CREATE UNIQUE INDEX ux_tenants_staff_code ON tenants (staff_code);
-- Modo estricto (apagado por defecto): solo entran con PIN los equipos que autoriza el dueño, como antes.
ALTER TABLE tenants ADD COLUMN pin_devices_only BOOLEAN NOT NULL DEFAULT false;
-- Minutos sin uso tras los que un ingreso con PIN vuelve a "¿Quién eres?" (0 = nunca).
ALTER TABLE tenants ADD COLUMN pin_idle_minutes INT NOT NULL DEFAULT 2;

-- Huella del PIN (HMAC con la llave del servidor) para que dos personas del mismo negocio no tengan el mismo PIN
-- sin tener que comparar contra todos los hash bcrypt. Los PIN viejos no la tienen hasta que se cambien.
ALTER TABLE users ADD COLUMN pin_fingerprint VARCHAR(64);
CREATE UNIQUE INDEX ux_users_pin_fingerprint ON users (tenant_id, pin_fingerprint) WHERE pin_fingerprint IS NOT NULL;
-- Desde qué equipo entró la última vez (para ver quién está trabajando hoy).
ALTER TABLE users ADD COLUMN last_login_device VARCHAR(60);

-- Equipos: si entraron con el código del negocio (no autorizados a mano) y quién lo usó por última vez.
ALTER TABLE pin_devices ADD COLUMN via_code BOOLEAN NOT NULL DEFAULT false;
ALTER TABLE pin_devices ADD COLUMN last_user_name VARCHAR(120);
