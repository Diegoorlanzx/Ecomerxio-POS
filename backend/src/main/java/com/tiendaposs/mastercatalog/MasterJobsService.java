package com.tiendaposs.mastercatalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.tiendaposs.media.MediaStorage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Tareas de fondo del catálogo maestro (PLAN_FUENTES_CATALOGO):
 * <ul>
 *   <li>BACKFILL (Fase 2): los productos con código de barras que las tiendas ya tienen (o crearon desde la última vez)
 *       ayudan a la base, una vez al día y por lotes.</li>
 *   <li>OFF_SYNC (Fase 4): cada semana trae de Open Food Facts lo nuevo o modificado de Colombia y los productos 770 vendidos en
 *       países vecinos.</li>
 *   <li>OFF_UPLOAD (Fase 5): cada semana sube a Open Food Facts lo aprobado en Ecomerxio que allá no existe (solo con la
 *       cuenta de Ecomerxio en OFF_USER / OFF_PASSWORD), con la foto compartida si la hay.</li>
 * </ul>
 * Cada tarea se puede pausar o correr a mano desde el Super Admin. Con {@code app.scheduler.enabled=false} no corren solas.
 */
@Service
public class MasterJobsService {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(MasterJobsService.class);
    static final int SYNC_PAGE = 100, SYNC_MAX_PAGES = 20, UPLOAD_MAX = 50;
    static final Set<String> JOBS = Set.of("BACKFILL", "OFF_SYNC", "OFF_UPLOAD", "LOSPRECIOS_SYNC");

    private final JdbcTemplate jdbc;
    private final MasterContributionService contributions;
    private final MasterOffLookupService off;
    private final MasterOffClient client;
    private final LosPreciosService losPrecios;
    private final boolean scheduler;
    private final String offUser, offPassword;
    private final long pauseMs;
    private final Map<String, AtomicBoolean> running = new HashMap<>();

    public MasterJobsService(JdbcTemplate jdbc, MasterContributionService contributions, MasterOffLookupService off, MasterOffClient client, LosPreciosService losPrecios,
                             @Value("${app.scheduler.enabled:true}") boolean scheduler,
                             @Value("${app.master-catalog.off-user:}") String offUser, @Value("${app.master-catalog.off-password:}") String offPassword,
                             @Value("${app.master-catalog.off-search-pause-ms:7000}") long pauseMs) {
        this.jdbc = jdbc;
        this.contributions = contributions;
        this.off = off;
        this.client = client;
        this.losPrecios = losPrecios;
        this.scheduler = scheduler;
        this.offUser = offUser == null ? "" : offUser.trim();
        this.offPassword = offPassword == null ? "" : offPassword;
        this.pauseMs = pauseMs;
        JOBS.forEach(j -> running.put(j, new AtomicBoolean(false)));
    }

    public boolean uploadConfigured() {
        return !offUser.isEmpty() && !offPassword.isEmpty();
    }

    // ------------------------------------------------------------------ horario

    @Scheduled(cron = "0 15 2 * * *", zone = "America/Bogota")
    public void nightlyBackfill() {
        if (scheduler) run("BACKFILL", false);
    }

    @Scheduled(cron = "0 0 4 * * SUN", zone = "America/Bogota")
    public void weeklySync() {
        if (scheduler) run("OFF_SYNC", false);
    }

    @Scheduled(cron = "0 0 3 * * SUN", zone = "America/Bogota")
    public void weeklyLosPrecios() {
        if (scheduler) run("LOSPRECIOS_SYNC", false);
    }

    @Scheduled(cron = "0 0 5 * * SUN", zone = "America/Bogota")
    public void weeklyUpload() {
        if (scheduler) run("OFF_UPLOAD", false);
    }

    /** Corre una tarea (si no está pausada, salvo {@code force}) y devuelve la nota con el resultado. Nunca dos a la vez. */
    public String run(String job, boolean force) {
        if (!JOBS.contains(job)) throw new IllegalArgumentException(job);
        Boolean enabled = jdbc.queryForObject("SELECT enabled FROM master_jobs WHERE name = ?", Boolean.class, job);
        if (!force && !Boolean.TRUE.equals(enabled)) return "pausada";
        if (!running.get(job).compareAndSet(false, true)) return "ya está corriendo";
        String note;
        try {
            note = switch (job) {
                case "BACKFILL" -> backfill();
                case "OFF_SYNC" -> sync();
                case "LOSPRECIOS_SYNC" -> losPrecios.sync();
                default -> upload();
            };
        } catch (Exception e) {
            log.warn("Tarea {} del catálogo falló", job, e);
            note = "error: " + e;
        } finally {
            running.get(job).set(false);
        }
        jdbc.update("UPDATE master_jobs SET last_run = now(), last_note = ? WHERE name = ?", cut(note, 300), job);
        return note;
    }

    public List<Map<String, Object>> status() {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT name, enabled, last_run AS \"lastRun\", last_note AS \"lastNote\" FROM master_jobs ORDER BY name");
        for (Map<String, Object> r : rows) {
            r.put("running", running.get((String) r.get("name")).get());
            if ("OFF_UPLOAD".equals(r.get("name"))) r.put("configured", uploadConfigured());
            if ("LOSPRECIOS_SYNC".equals(r.get("name"))) r.put("configured", losPrecios.configured());
        }
        return rows;
    }

    public void setEnabled(String job, boolean enabled) {
        if (!JOBS.contains(job)) throw new IllegalArgumentException(job);
        jdbc.update("UPDATE master_jobs SET enabled = ? WHERE name = ?", enabled, job);
    }

    // ------------------------------------------------------------------ Fase 2: catálogos actuales de las tiendas

    String backfill() {
        Instant last = jdbc.queryForObject("SELECT last_run FROM master_jobs WHERE name = 'BACKFILL'", Instant.class);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT p.tenant_id, p.id FROM products p
                JOIN product_presentations pr ON pr.product_id = p.id AND pr.is_base AND pr.active
                LEFT JOIN store_settings s ON s.tenant_id = p.tenant_id
                WHERE p.status = 'ACTIVE' AND pr.barcode IS NOT NULL AND coalesce(s.share_catalog, true)
                  AND (CAST(? AS timestamptz) IS NULL OR p.created_at > ?)
                  AND NOT EXISTS (SELECT 1 FROM master_contributions mc WHERE mc.tenant_id = p.tenant_id AND mc.barcode = pr.barcode)
                ORDER BY p.tenant_id, p.id""", last == null ? null : java.sql.Timestamp.from(last), last == null ? null : java.sql.Timestamp.from(last));
        Map<Long, List<Long>> byTenant = new LinkedHashMap<>();
        for (Map<String, Object> r : rows) {
            byTenant.computeIfAbsent(((Number) r.get("tenant_id")).longValue(), k -> new ArrayList<>()).add(((Number) r.get("id")).longValue());
        }
        int total = 0;
        for (Map.Entry<Long, List<Long>> e : byTenant.entrySet()) {
            total += contributions.recordProducts(e.getKey(), e.getValue(), MasterContributionService.CATALOGO_ACTUAL);
        }
        return total + " aportes de " + byTenant.size() + " tiendas";
    }

    // ------------------------------------------------------------------ Fase 4: sincronización semanal con Open Food Facts

    String sync() {
        Long cursor = jdbc.queryForObject("SELECT cursor_ts FROM master_jobs WHERE name = 'OFF_SYNC'", Long.class);
        // Primera vez: lo modificado en los últimos 60 días (lo anterior ya viene en el archivo de la base).
        long since = cursor != null ? cursor : Instant.now().minusSeconds(60L * 86400).getEpochSecond();
        long newest = since;
        int added = 0, seen = 0;
        String[] queries = {
                "countries:\"en:colombia\" AND last_modified_t:>" + since,
                "countries:(\"en:ecuador\" OR \"en:venezuela\" OR \"en:peru\" OR \"en:panama\" OR \"en:mexico\") AND code:770* AND last_modified_t:>" + since};
        for (String q : queries) {
            for (int page = 1; page <= SYNC_MAX_PAGES; page++) {
                Optional<JsonNode> res = client.search(q, page, SYNC_PAGE, "-last_modified_t");
                if (res.isEmpty()) break;
                JsonNode hits = res.get().path("hits");
                for (JsonNode h : hits) {
                    seen++;
                    newest = Math.max(newest, h.path("last_modified_t").asLong(0));
                    String code = h.path("code").asText("");
                    Integer has = jdbc.queryForObject("SELECT count(*) FROM master_products WHERE barcode = ?", Integer.class, code);
                    if (has != null && has == 0 && off.saveFromOff("OFF", h, code, "OFF_SYNC")) added++;
                }
                if (page >= res.get().path("page_count").asInt(0) || hits.isEmpty()) break;
                pause();                     // Open Food Facts permite ~10 búsquedas por minuto
            }
        }
        jdbc.update("UPDATE master_jobs SET cursor_ts = ? WHERE name = 'OFF_SYNC'", newest);
        return added + " productos nuevos de " + seen + " revisados";
    }

    private void pause() {
        try {
            Thread.sleep(pauseMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ------------------------------------------------------------------ Fase 5: devolver a Open Food Facts

    String upload() {
        if (!uploadConfigured()) return "sin cuenta de Open Food Facts (OFF_USER / OFF_PASSWORD)";
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT m.barcode, m.name, m.display_name, m.brand, m.quantity FROM master_products m
                WHERE m.status = 'ACTIVO' AND m.code_type = 'REAL' AND m.source NOT IN ('OFF', 'OBF', 'OPF')
                  AND NOT EXISTS (SELECT 1 FROM master_off_uploads u WHERE u.barcode = m.barcode)
                ORDER BY m.uses DESC, m.id LIMIT ?""", UPLOAD_MAX);
        int ok = 0, already = 0, errors = 0;
        for (Map<String, Object> r : rows) {
            String code = (String) r.get("barcode");
            if (!MasterText.validGtin(code)) continue;
            if (client.product("world.openfoodfacts.org", code).isPresent()) {
                jdbc.update("INSERT INTO master_off_uploads (barcode, status) VALUES (?, 'YA_ESTABA') ON CONFLICT DO NOTHING", code);
                already++;
                continue;
            }
            Map<String, String> f = new LinkedHashMap<>();
            f.put("code", code);
            f.put("lang", "es");
            f.put("product_name_es", (String) r.get("name"));
            if (r.get("brand") != null) f.put("brands", (String) r.get("brand"));
            if (r.get("quantity") != null) f.put("quantity", (String) r.get("quantity"));
            f.put("countries", "Colombia");
            f.put("comment", "Aportado por tiendas de Ecomerxio POS (Colombia)");
            String err = client.write(offUser, offPassword, f);
            boolean photo = false;
            if (err == null) {
                List<String> data = jdbc.queryForList("SELECT data FROM master_photos WHERE barcode = ? AND status = 'ACTIVO'", String.class, code);
                if (!data.isEmpty()) {
                    MediaStorage.Decoded d = MediaStorage.decode(data.get(0));
                    photo = d != null && client.uploadFront(offUser, offPassword, code, d.bytes(), d.contentType()) == null;
                }
                ok++;
            } else {
                errors++;
            }
            jdbc.update("INSERT INTO master_off_uploads (barcode, status, photo, note) VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING",
                    code, err == null ? "SUBIDO" : "ERROR", photo, cut(err, 300));
        }
        return ok + " subidos, " + already + " ya estaban, " + errors + " con error";
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }
}
