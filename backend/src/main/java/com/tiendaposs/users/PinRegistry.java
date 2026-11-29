package com.tiendaposs.users;

import com.tiendaposs.auth.Passwords;
import com.tiendaposs.common.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

/**
 * Pone y quita PIN. Dentro de un negocio cada PIN es de una sola persona: con el PIN fijo que sirve en cualquier
 * equipo, dos meseros con el mismo PIN podrían entrar uno como el otro. Para comprobarlo sin recorrer todos los
 * hash bcrypt se guarda además una huella HMAC (llave del servidor + negocio + PIN). Los PIN anteriores a la huella
 * se comparan con bcrypt (son pocos y van desapareciendo a medida que se cambian).
 */
@Component
public class PinRegistry {

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final byte[] key;

    public PinRegistry(UserRepository users, PasswordEncoder encoder, @Value("${app.jwt.secret}") String secret) {
        this.users = users;
        this.encoder = encoder;
        this.key = ("pin-fingerprint:" + secret).getBytes(StandardCharsets.UTF_8);
    }

    public String fingerprint(Long tenantId, String pin) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal((tenantId + ":" + pin).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** ¿Alguien más del negocio (distinto de exceptUserId) ya tiene este PIN? */
    public boolean taken(Long tenantId, String pin, Long exceptUserId) {
        String fp = fingerprint(tenantId, pin);
        List<User> all = users.findByTenantIdOrderByFullNameAsc(tenantId);
        for (User u : all) {
            if (u.getId().equals(exceptUserId) || u.getPinHash() == null) continue;
            if (fp.equals(u.getPinFingerprint())) return true;
            if (u.getPinFingerprint() == null && encoder.matches(pin, u.getPinHash())) return true;
        }
        return false;
    }

    /** Valida (formato y que nadie más lo tenga) y asigna el PIN. */
    public void assign(User u, String pin, String field) {
        Passwords.validatePin(field, pin);
        if (taken(u.getTenantId(), pin, u.getId())) throw ApiException.field(field, "otra persona del negocio ya tiene ese PIN: elige otro");
        u.setPinHash(encoder.encode(pin));
        u.setPinFingerprint(fingerprint(u.getTenantId(), pin));
    }

    public void clear(User u) {
        u.setPinHash(null);
        u.setPinFingerprint(null);
    }

    /** PIN al azar que nadie del negocio tiene (ni los ya repartidos en esta misma tanda: {@code reserved}). */
    public String randomFree(Long tenantId, Set<String> reserved) {
        for (int i = 0; i < 200; i++) {
            String p = Passwords.randomPin();
            if (reserved.contains(p) || taken(tenantId, p, null)) continue;
            reserved.add(p);
            return p;
        }
        throw ApiException.badRequest("No se pudo generar un PIN libre: intenta de nuevo.");
    }
}
