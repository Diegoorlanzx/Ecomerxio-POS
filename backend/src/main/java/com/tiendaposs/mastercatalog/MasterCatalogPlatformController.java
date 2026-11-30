package com.tiendaposs.mastercatalog;

import com.tiendaposs.audit.AuditService;
import com.tiendaposs.auth.RateLimiter;
import com.tiendaposs.common.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;

/**
 * Fase 5: curaduría del catálogo maestro para el Super Admin de Ecomerxio. Igual que PlatformAdminController: solo la
 * llama el backend de Ecomerxio con X-Platform-Key; sin la variable configurada todo responde 404.
 */
@RestController
@RequestMapping("/api/platform/master-catalog")
public class MasterCatalogPlatformController {

    private final String key;
    private final MasterCatalogAdminService admin;
    private final RateLimiter limiter;

    public MasterCatalogPlatformController(@Value("${app.platform.admin-key:}") String key, MasterCatalogAdminService admin, RateLimiter limiter) {
        this.key = key == null ? "" : key.trim();
        this.admin = admin;
        this.limiter = limiter;
    }

    private void check(String provided) {
        if (key.isEmpty()) throw ApiException.notFound("No encontrado");
        boolean ok = provided != null && MessageDigest.isEqual(provided.trim().getBytes(StandardCharsets.UTF_8), key.getBytes(StandardCharsets.UTF_8));
        if (!ok) {
            limiter.check("platform", AuditService.clientIp());
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Llave de plataforma inválida");
        }
    }

    @GetMapping("/summary")
    public Map<String, Object> summary(@RequestHeader(value = "X-Platform-Key", required = false) String k,
                                       @RequestParam(defaultValue = "30") int days) {
        check(k);
        return admin.summary(days);
    }

    @GetMapping("/review")
    public List<Map<String, Object>> review(@RequestHeader(value = "X-Platform-Key", required = false) String k) {
        check(k);
        return admin.reviewQueue();
    }

    @GetMapping("/conflicts")
    public Map<String, Object> conflicts(@RequestHeader(value = "X-Platform-Key", required = false) String k) {
        check(k);
        return admin.conflicts();
    }

    @GetMapping("/corrections")
    public List<Map<String, Object>> corrections(@RequestHeader(value = "X-Platform-Key", required = false) String k) {
        check(k);
        return admin.corrections();
    }

    public record CorrectionRequest(Long masterId, String proposed, boolean accept) {
    }

    @PostMapping("/corrections")
    public Map<String, Object> correction(@RequestHeader(value = "X-Platform-Key", required = false) String k, @RequestBody CorrectionRequest r) {
        check(k);
        admin.applyCorrection(r.masterId(), r.proposed(), r.accept());
        return Map.of("ok", true);
    }

    @GetMapping("/items")
    public Map<String, Object> items(@RequestHeader(value = "X-Platform-Key", required = false) String k,
                                     @RequestParam(required = false) String q, @RequestParam(required = false) String status,
                                     @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        check(k);
        return admin.items(q, status, page, size);
    }

    @PutMapping("/items/{id}")
    public Map<String, Object> update(@RequestHeader(value = "X-Platform-Key", required = false) String k, @PathVariable Long id,
                                      @RequestBody MasterCatalogAdminService.ItemUpdate u) {
        check(k);
        admin.update(id, u);
        return Map.of("ok", true);
    }

    public record MergeRequest(Long keepId, Long dropId) {
    }

    @PostMapping("/merge")
    public Map<String, Object> merge(@RequestHeader(value = "X-Platform-Key", required = false) String k, @RequestBody MergeRequest r) {
        check(k);
        admin.merge(r.keepId(), r.dropId());
        return Map.of("ok", true);
    }

    @GetMapping("/api-keys")
    public List<Map<String, Object>> apiKeys(@RequestHeader(value = "X-Platform-Key", required = false) String k) {
        check(k);
        return admin.apiKeys();
    }

    public record ApiKeyRequest(String name, Integer dailyLimit) {
    }

    @PostMapping("/api-keys")
    public Map<String, Object> createApiKey(@RequestHeader(value = "X-Platform-Key", required = false) String k, @RequestBody ApiKeyRequest r) {
        check(k);
        return admin.createApiKey(r.name(), r.dailyLimit());
    }

    public record ActiveRequest(boolean active) {
    }

    @PutMapping("/api-keys/{id}")
    public Map<String, Object> setActive(@RequestHeader(value = "X-Platform-Key", required = false) String k, @PathVariable Long id,
                                         @RequestBody ActiveRequest r) {
        check(k);
        admin.setApiKeyActive(id, r.active());
        return Map.of("ok", true);
    }
}
