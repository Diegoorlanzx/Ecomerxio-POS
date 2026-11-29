-- Empleados que entran con PIN en los equipos del negocio (sin correo): meseros, cocina, cajeros de turno.

-- El correo deja de ser obligatorio: un empleado "solo PIN" no tiene correo ni contraseña con la que entrar desde
-- fuera. El índice único por correo sigue igual (varios NULL no chocan).
ALTER TABLE users ALTER COLUMN email DROP NOT NULL;

-- Equipos del negocio (tablet de meseros, computador de la caja, pantalla de cocina) autorizados por el dueño o un
-- administrador. Solo desde un equipo autorizado se puede entrar con PIN. Se guarda solo el hash del código.
CREATE TABLE pin_devices (
    id           BIGSERIAL PRIMARY KEY,
    tenant_id    BIGINT NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    name         VARCHAR(60) NOT NULL,
    token_hash   VARCHAR(64) NOT NULL UNIQUE,
    created_by   VARCHAR(120),
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_used_at TIMESTAMPTZ,
    revoked_at   TIMESTAMPTZ
);
CREATE INDEX ix_pin_devices_tenant ON pin_devices (tenant_id);
