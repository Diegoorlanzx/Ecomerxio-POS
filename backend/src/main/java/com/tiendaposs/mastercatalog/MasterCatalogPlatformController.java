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
    private final MasterImportService imports;
    private final MasterJobsService jobs;
    private final RateLimiter limiter;

    public MasterCatalogPlatformController(@Value("${app.platform.admin-key:}") String key, MasterCatalogAdminService admin, RateLimiter limiter,
                                           MasterImportService imports, MasterJobsService jobs) {
        this.imports = imports;
        this.jobs = jobs;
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

    // ---------------- PLAN_FUENTES_CATALOGO ----------------

    /** Fase 3: importar una lista (Excel o CSV). Con apply=false solo muestra la vista previa. */
    @PostMapping("/import")
    public MasterImportService.ImportResult importList(@RequestHeader(value = "X-Platform-Key", required = false) String k,
                                                      @RequestBody MasterImportService.ImportRequest r) {
        check(k);
        return imports.importList(r);
    }

    /** Fase 3: un producto suelto en la base. */
    @PostMapping("/items")
    public Map<String, Object> create(@RequestHeader(value = "X-Platform-Key", required = false) String k, @RequestBody MasterImportService.NewItem it) {
        check(k);
        return imports.create(it);
    }

    @GetMapping("/jobs")
    public List<Map<String, Object>> jobs(@RequestHeader(value = "X-Platform-Key", required = false) String k) {
        check(k);
        return jobs.status();
    }

    /** Corre una tarea ya (BACKFILL, OFF_SYNC, OFF_UPLOAD) aunque esté pausada. */
    @PostMapping("/jobs/{name}/run")
    public Map<String, Object> runJob(@RequestHeader(value = "X-Platform-Key", required = false) String k, @PathVariable String name) {
        check(k);
        if (!MasterJobsService.JOBS.contains(name)) throw ApiException.notFound("No existe");
        // En segundo plano: la sincronización puede tardar minutos y Ecomerxio espera la respuesta máx. 30 s.
        java.util.concurrent.CompletableFuture.runAsync(() -> jobs.run(name, true));
        return Map.of("note", "Tarea iniciada: el resultado aparece aquí en unos minutos");
    }

    public record JobRequest(boolean enabled) {
    }

    @PutMapping("/jobs/{name}")
    public Map<String, Object> setJob(@RequestHeader(value = "X-Platform-Key", required = false) String k, @PathVariable String name,
                                      @RequestBody JobRequest r) {
        check(k);
        if (!MasterJobsService.JOBS.contains(name)) throw ApiException.notFound("No existe");
        jobs.setEnabled(name, r.enabled());
        return Map.of("ok", true);
    }

    @GetMapping("/photos")
    public List<Map<String, Object>> photos(@RequestHeader(value = "X-Platform-Key", required = false) String k,
                                            @RequestParam(required = false) String status) {
        check(k);
        return admin.photos(status);
    }

    public record PhotoStatus(String status) {
    }

    @PutMapping("/photos/{id}")
    public Map<String, Object> photoStatus(@RequestHeader(value = "X-Platform-Key", required = false) String k, @PathVariable Long id,
                                           @RequestBody PhotoStatus r) {
        check(k);
        admin.setPhotoStatus(id, r.status());
        return Map.of("ok", true);
    }

    /** Fase 8: nombres en MAYÚSCULAS sostenidas → formato normal. */
    @PostMapping("/fix-caps")
    public Map<String, Object> fixCaps(@RequestHeader(value = "X-Platform-Key", required = false) String k) {
        check(k);
        return Map.of("fixed", admin.fixCaps());
    }
}
