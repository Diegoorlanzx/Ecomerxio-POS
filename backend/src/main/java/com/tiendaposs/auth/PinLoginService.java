package com.tiendaposs.auth;

import com.tiendaposs.audit.AuditService;
import com.tiendaposs.auth.AuthDtos.LoginResponse;
import com.tiendaposs.common.ApiException;
import com.tiendaposs.security.AuthUser;
import com.tiendaposs.security.CurrentUser;
import com.tiendaposs.security.JwtService;
import com.tiendaposs.tenant.Tenant;
import com.tiendaposs.tenant.TenantRepository;
import com.tiendaposs.tenant.TenantContext;
import com.tiendaposs.users.User;
import com.tiendaposs.users.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

/**
 * Ingreso con PIN. Cada empleado tiene UN PIN fijo que le sirve en cualquier equipo del negocio: la primera vez que usa
 * un celular o una tablet escribe el código del negocio (lo ve el dueño en Empleados) y ese equipo queda recordado;
 * desde ahí toca su nombre y escribe su PIN. Un PIN de 4 números no sirve solo: hace falta el código del negocio para
 * llegar a la lista de nombres, cada equipo y cada IP tienen límite de intentos y 5 PIN malos bloquean a la persona
 * (y avisan al dueño). Modo estricto opcional ("Solo en equipos autorizados"): el código no sirve y solo entran los
 * equipos que el dueño autoriza a mano. Los dueños siempre entran con correo y contraseña.
 */
@Service
public class PinLoginService {

    private final JdbcTemplate jdbc;
    private final UserRepository users;
    private final TenantRepository tenants;
    private final PasswordEncoder encoder;
    private final JwtService jwt;
    private final AuditService audit;
    private final AuthService auth;
    private final int maxFailed;
    private final int lockMinutes;
    private final SecureRandom random = new SecureRandom();
    /** Letras y números sin los que se confunden (0/O, 1/I/L). */
    private static final String CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    static final int MAX_DEVICES = 60;

    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private com.tiendaposs.notifications.NotificationService notifications;

    public PinLoginService(JdbcTemplate jdbc, UserRepository users, TenantRepository tenants, PasswordEncoder encoder, JwtService jwt,
                           AuditService audit, AuthService auth,
                           @Value("${app.login.max-failed-attempts}") int maxFailed,
                           @Value("${app.login.lock-minutes}") int lockMinutes) {
        this.jdbc = jdbc;
        this.users = users;
        this.tenants = tenants;
        this.encoder = encoder;
        this.jwt = jwt;
        this.audit = audit;
        this.auth = auth;
        this.maxFailed = maxFailed;
        this.lockMinutes = lockMinutes;
    }

    // ---------------- Equipos autorizados ----------------

    /** viaCode: entró con el código del negocio (no lo autorizó nadie a mano). lastUserName: quién lo usó por última vez. */
    public record DeviceDto(Long id, String name, String createdBy, Instant createdAt, Instant lastUsedAt, boolean viaCode, String lastUserName) {
    }

    /** token: se muestra una sola vez y se guarda en el equipo; el servidor solo guarda su hash. */
    public record NewDevice(Long id, String name, String token) {
    }

    @Transactional
    public NewDevice enroll(String name) {
        Long t = TenantContext.require();
        AuthUser me = CurrentUser.get();
        String clean = name == null || name.isBlank() ? "Equipo del negocio" : name.trim();
        if (clean.length() > 60) throw ApiException.field("name", "máximo 60 caracteres");
        long active = count("SELECT count(*) FROM pin_devices WHERE tenant_id = ? AND revoked_at IS NULL", t);
        if (active >= MAX_DEVICES) throw ApiException.badRequest("Ya hay " + MAX_DEVICES + " equipos registrados: quita alguno que ya no se use.");
        String token = Passwords.randomToken();
        Long id = jdbc.queryForObject("INSERT INTO pin_devices (tenant_id, name, token_hash, created_by) VALUES (?,?,?,?) RETURNING id",
                Long.class, t, clean, Passwords.sha256(token), me.fullName());
        audit.sensitive("EQUIPO_PIN_AUTORIZADO", "DEVICE", id, "Autorizó el equipo \"" + clean + "\" para entrar con PIN");
        return new NewDevice(id, clean, token);
    }

    @Transactional(readOnly = true)
    public List<DeviceDto> devices() {
        return jdbc.query("SELECT id, name, created_by, created_at, last_used_at, via_code, last_user_name FROM pin_devices"
                        + " WHERE tenant_id = ? AND revoked_at IS NULL ORDER BY last_used_at DESC NULLS LAST, id DESC",
                (rs, i) -> new DeviceDto(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getTimestamp(4).toInstant(),
                        rs.getTimestamp(5) == null ? null : rs.getTimestamp(5).toInstant(), rs.getBoolean(6), rs.getString(7)),
                TenantContext.require());
    }

    @Transactional
    public void revoke(Long id) {
        Long t = TenantContext.require();
        int n = jdbc.update("UPDATE pin_devices SET revoked_at = now() WHERE id = ? AND tenant_id = ? AND revoked_at IS NULL", id, t);
        if (n == 0) throw ApiException.notFound("Equipo no encontrado");
        audit.sensitive("EQUIPO_PIN_QUITADO", "DEVICE", id, "Quitó el permiso de entrar con PIN a un equipo");
    }

    // ---------------- Ingreso ----------------

    public record StaffMember(Long id, String fullName, List<String> roles) {
    }

    /** idleMinutes: tras cuántos minutos sin uso se vuelve a "¿Quién eres?" (0 = nunca). */
    public record DeviceStaff(String storeName, String deviceName, List<StaffMember> staff, int idleMinutes) {
    }

    private record Device(Long id, Long tenantId, String name, boolean viaCode) {
    }

    private Device device(String token) {
        if (token == null || token.isBlank()) throw new ApiException(HttpStatus.UNAUTHORIZED, "Este equipo no está autorizado para entrar con PIN");
        List<Device> found = jdbc.query("SELECT id, tenant_id, name, via_code FROM pin_devices WHERE token_hash = ? AND revoked_at IS NULL",
                (rs, i) -> new Device(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getBoolean(4)), Passwords.sha256(token.trim()));
        if (found.isEmpty()) throw new ApiException(HttpStatus.UNAUTHORIZED, "Este equipo ya no puede entrar con PIN. Escribe otra vez el código del negocio o pídeselo al dueño.");
        Device d = found.get(0);
        Tenant tenant = tenants.findById(d.tenantId()).orElseThrow();
        if (!"ACTIVE".equals(tenant.getStatus())) throw new ApiException(HttpStatus.FORBIDDEN, "La tienda no está activa.");
        if (d.viaCode() && settings(d.tenantId()).devicesOnly()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Este negocio solo deja entrar con PIN en los equipos que autoriza el dueño.");
        }
        return d;
    }

    /** Quién puede entrar desde este equipo: empleados activos con PIN (los dueños entran con su contraseña). */
    @Transactional(readOnly = true)
    public DeviceStaff staff(String token) {
        Device d = device(token);
        Tenant tenant = tenants.findById(d.tenantId()).orElseThrow();
        List<StaffMember> list = users.findByTenantIdOrderByFullNameAsc(d.tenantId()).stream()
                .filter(u -> u.isActive() && u.getPinHash() != null && !u.isOwner())
                .map(u -> new StaffMember(u.getId(), u.getFullName(), u.getRoles().stream().map(r -> r.getName()).sorted().toList()))
                .toList();
        return new DeviceStaff(tenant.getName(), d.name(), list, settings(d.tenantId()).idleMinutes());
    }

    /** No es @Transactional a propósito: el intento fallido debe quedar guardado aunque el ingreso falle. */
    public LoginResponse login(String token, Long userId, String pin) {
        Device d = device(token);
        User u = userId == null ? null : users.findByIdAndTenantId(userId, d.tenantId()).orElse(null);
        if (u == null || u.getPinHash() == null || u.isOwner()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Ese usuario no entra con PIN en este equipo");
        }
        if (u.isLocked()) {
            long minutes = Math.max(1, Duration.between(Instant.now(), u.getLockedUntil()).toMinutes() + 1);
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Bloqueado por varios PIN equivocados. Intenta en " + minutes + " min o pídele al dueño que lo desbloquee.");
        }
        if (pin == null || !encoder.matches(pin.trim(), u.getPinHash())) {
            u.setFailedAttempts(u.getFailedAttempts() + 1);
            boolean locked = u.getFailedAttempts() >= maxFailed;
            if (locked) {
                u.setLockedUntil(Instant.now().plus(Duration.ofMinutes(lockMinutes)));
                u.setFailedAttempts(0);
            }
            users.save(u);
            audit.logFor(u.getTenantId(), u.getId(), u.getFullName(), locked ? "CUENTA_BLOQUEADA" : "LOGIN_FALLIDO",
                    (locked ? "Bloqueado " + lockMinutes + " min por PIN equivocado" : "PIN equivocado") + " en el equipo \"" + d.name() + "\"", true);
            if (locked) {
                notify(u.getTenantId(), u.getFullName() + " quedó bloqueado " + lockMinutes + " min",
                        "Escribió " + maxFailed + " veces un PIN equivocado en el equipo \"" + d.name() + "\". Si no fue él, cámbiale el PIN; si fue él, puedes desbloquearlo en Empleados.",
                        "PIN_BLOQUEO:" + u.getId() + ":" + Instant.now().getEpochSecond() / 60);
            }
            throw new ApiException(HttpStatus.UNAUTHORIZED, "PIN incorrecto");
        }
        if (!u.isActive()) throw new ApiException(HttpStatus.FORBIDDEN, "Este usuario está desactivado. Habla con el dueño de la tienda.");
        u.setFailedAttempts(0);
        u.setLockedUntil(null);
        u.setLastLoginAt(Instant.now());
        u.setLastLoginDevice(d.name());
        users.save(u);
        jdbc.update("UPDATE pin_devices SET last_used_at = ?, last_user_name = ? WHERE id = ?", Timestamp.from(Instant.now()), u.getFullName(), d.id());
        audit.logFor(u.getTenantId(), u.getId(), u.getFullName(), "LOGIN", "Entró con PIN en el equipo \"" + d.name() + "\"", false);
        return new LoginResponse(jwt.generate(u.getId(), u.getTenantId(), u.getTokenVersion()), jwt.expirationMinutes(), auth.me(u));
    }

    // ---------------- Código del negocio y ajustes ----------------

    /** Ajustes del ingreso con PIN que ve el dueño en Empleados. code va con guion (FOGO-7K2M); se escribe con o sin él. */
    public record TeamAccess(String code, boolean devicesOnly, int idleMinutes, long activeUsers, Integer maxUsers) {
    }

    private record Settings(String code, boolean devicesOnly, int idleMinutes) {
    }

    private Settings settings(Long tenantId) {
        return jdbc.queryForObject("SELECT staff_code, pin_devices_only, pin_idle_minutes FROM tenants WHERE id = ?",
                (rs, i) -> new Settings(rs.getString(1), rs.getBoolean(2), rs.getInt(3)), tenantId);
    }

    @Transactional
    public TeamAccess teamAccess() {
        Long t = TenantContext.require();
        Settings s = settings(t);
        String code = s.code() != null ? s.code() : newCode(t);
        long active = count("SELECT count(*) FROM users WHERE tenant_id = ? AND active", t);
        Tenant tenant = tenants.findById(t).orElseThrow();
        int max = com.tiendaposs.tenant.Plans.of(tenant.getPlan()).maxUsers();
        return new TeamAccess(pretty(code), s.devicesOnly(), s.idleMinutes(), active, max == com.tiendaposs.tenant.Plans.UNLIMITED ? null : max);
    }

    @Transactional
    public TeamAccess updateTeamAccess(Boolean devicesOnly, Integer idleMinutes) {
        Long t = TenantContext.require();
        Settings before = settings(t);
        if (idleMinutes != null) {
            if (idleMinutes < 0 || idleMinutes > 120) throw ApiException.field("idleMinutes", "entre 0 y 120 minutos");
            jdbc.update("UPDATE tenants SET pin_idle_minutes = ? WHERE id = ?", idleMinutes, t);
        }
        if (devicesOnly != null && devicesOnly != before.devicesOnly()) {
            jdbc.update("UPDATE tenants SET pin_devices_only = ? WHERE id = ?", devicesOnly, t);
            if (devicesOnly) {
                // Los que entraron con el código dejan de servir: solo quedan los autorizados a mano.
                int n = jdbc.update("UPDATE pin_devices SET revoked_at = now() WHERE tenant_id = ? AND via_code AND revoked_at IS NULL", t);
                audit.sensitive("PIN_SOLO_EQUIPOS", "TENANT", t, "Activó \"Solo en equipos autorizados\" (" + n + " equipos con código quedaron por fuera)");
            } else {
                audit.sensitive("PIN_SOLO_EQUIPOS", "TENANT", t, "Desactivó \"Solo en equipos autorizados\": el código del negocio vuelve a servir");
            }
        }
        return teamAccess();
    }

    /** Código nuevo: los equipos que ya entraron siguen funcionando; el viejo ya no sirve para agregar equipos. */
    @Transactional
    public TeamAccess rotateCode() {
        Long t = TenantContext.require();
        newCode(t);
        audit.sensitive("CODIGO_NEGOCIO_CAMBIADO", "TENANT", t, "Cambió el código del negocio para entrar con PIN");
        return teamAccess();
    }

    /** Palabras de relleno que no ayudan a reconocer el negocio en el código. */
    private static final String FILLER = "\\b(RESTAURANTE|RESTAURANT|TIENDA|BAR|CAFE|CAFETERIA|DROGUERIA|MINIMERCADO|SUPERMERCADO|LA|EL|LOS|LAS|DE|DEL|Y)\\b";

    private String newCode(Long tenantId) {
        String name = tenants.findById(tenantId).map(Tenant::getName).orElse("");
        String plain = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toUpperCase(Locale.ROOT);
        // El prefijo conserva el nombre (FOGO, PANA…) para reconocerlo; solo la parte al azar evita O, I y L.
        String cleaned = plain.replaceAll(FILLER, " ").replaceAll("[^A-Z]", "");
        String all = plain.replaceAll("[^A-Z]", "");
        String prefix = cleaned.length() >= 3 ? cleaned : all;
        if (prefix.length() > 4) prefix = prefix.substring(0, 4);
        for (int attempt = 0; attempt < 20; attempt++) {
            StringBuilder b = new StringBuilder(prefix);
            while (b.length() < 4) b.append(CODE_ALPHABET.charAt(random.nextInt(CODE_ALPHABET.length())));
            for (int i = 0; i < 4; i++) b.append(CODE_ALPHABET.charAt(random.nextInt(CODE_ALPHABET.length())));
            String code = b.toString();
            if (count("SELECT count(*) FROM tenants WHERE staff_code = ?", code) == 0) {
                jdbc.update("UPDATE tenants SET staff_code = ? WHERE id = ?", code, tenantId);
                return code;
            }
        }
        throw new IllegalStateException("No se pudo generar el código del negocio");
    }

    static String pretty(String code) {
        return code.length() > 4 ? code.substring(0, 4) + "-" + code.substring(4) : code;
    }

    static String normalizeCode(String code) {
        return code == null ? "" : code.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }

    /** Lo que recibe un equipo que entra con el código del negocio: igual que uno autorizado a mano. */
    public record JoinedDevice(Long id, String name, String token, String storeName) {
    }

    /** Pública: el empleado escribe el código del negocio en un equipo nuevo. */
    @Transactional
    public JoinedDevice join(String code, String deviceName) {
        String c = normalizeCode(code);
        List<Long> found = c.length() < 6 ? List.of() : jdbc.queryForList("SELECT id FROM tenants WHERE staff_code = ?", Long.class, c);
        if (found.isEmpty()) throw ApiException.field("code", "ese código no existe: revísalo con el dueño del negocio");
        Long t = found.get(0);
        Tenant tenant = tenants.findById(t).orElseThrow();
        if (!"ACTIVE".equals(tenant.getStatus())) throw new ApiException(HttpStatus.FORBIDDEN, "La tienda no está activa.");
        if (settings(t).devicesOnly()) {
            throw ApiException.field("code", "este negocio solo deja entrar con PIN en los equipos que autoriza el dueño: pídele que autorice este");
        }
        String clean = deviceName == null || deviceName.isBlank() ? "Equipo" : deviceName.trim();
        if (clean.length() > 60) clean = clean.substring(0, 60);
        // Si se llenó, se libera el equipo con código que lleve más tiempo sin usarse.
        if (count("SELECT count(*) FROM pin_devices WHERE tenant_id = ? AND revoked_at IS NULL", t) >= MAX_DEVICES) {
            jdbc.update("UPDATE pin_devices SET revoked_at = now() WHERE id = (SELECT id FROM pin_devices WHERE tenant_id = ? AND via_code"
                    + " AND revoked_at IS NULL ORDER BY COALESCE(last_used_at, created_at) LIMIT 1)", t);
        }
        String token = Passwords.randomToken();
        Long id = jdbc.queryForObject("INSERT INTO pin_devices (tenant_id, name, token_hash, created_by, via_code) VALUES (?,?,?,?,true) RETURNING id",
                Long.class, t, clean, Passwords.sha256(token), "Código del negocio");
        audit.logFor(t, null, "Equipo nuevo", "EQUIPO_CON_CODIGO", "Un equipo (" + clean + ") entró con el código del negocio", false);
        return new JoinedDevice(id, clean, token, tenant.getName());
    }

    /** Pública: "Olvidé mi PIN" desde la pantalla de ingreso. Le llega un aviso a quien maneja los empleados. */
    @Transactional
    public void forgotPin(String token, Long userId) {
        Device d = device(token);
        User u = userId == null ? null : users.findByIdAndTenantId(userId, d.tenantId()).orElse(null);
        if (u == null || u.getPinHash() == null || u.isOwner() || !u.isActive()) throw ApiException.notFound("Empleado no encontrado");
        audit.logFor(d.tenantId(), u.getId(), u.getFullName(), "PIN_OLVIDADO", "Dijo que olvidó su PIN en el equipo \"" + d.name() + "\"", false);
        notify(d.tenantId(), u.getFullName() + " olvidó su PIN",
                "Lo pidió desde el equipo \"" + d.name() + "\". Ponle uno nuevo en Más → Empleados → " + u.getFullName() + " → Cambiar PIN.",
                "PIN_OLVIDO:" + u.getId() + ":" + LocalDate.now());
    }

    private void notify(Long tenantId, String title, String body, String dedup) {
        try {
            notifications.notifyNow(tenantId, com.tiendaposs.notifications.NotificationType.ACCESO_EMPLEADOS, title, body, "/usuarios", dedup);
        } catch (Exception e) {
            // El aviso nunca debe tumbar el ingreso.
        }
    }


    private long count(String sql, Object... args) {
        Long n = jdbc.queryForObject(sql, Long.class, args);
        return n == null ? 0 : n;
    }
}
