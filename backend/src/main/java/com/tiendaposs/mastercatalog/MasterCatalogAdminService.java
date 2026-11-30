package com.tiendaposs.mastercatalog;

import com.tiendaposs.common.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;

/**
 * Fase 5: curaduría del catálogo maestro desde el Super Admin de Ecomerxio. Nunca muestra qué tienda aportó qué:
 * solo cuántas tiendas coinciden.
 */
@Service
public class MasterCatalogAdminService {

    private final JdbcTemplate jdbc;

    public MasterCatalogAdminService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Métricas: tamaño de la base, % de productos autollenados (meta > 60 %), aportes y lo más pedido que falta. */
    @Transactional(readOnly = true)
    public Map<String, Object> summary(int days) {
        int d = Math.max(1, Math.min(days, 365));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("byStatus", jdbc.queryForList("SELECT status, code_type AS \"codeType\", source, count(*) AS n FROM master_products "
                + "GROUP BY status, code_type, source ORDER BY status, code_type, source"));
        Map<String, Object> ev = jdbc.queryForMap("SELECT count(*) FILTER (WHERE kind = 'AUTOLLENADO') AS auto, count(*) AS total "
                + "FROM master_events WHERE created_at > now() - make_interval(days => ?)", d);
        long auto = ((Number) ev.get("auto")).longValue(), total = ((Number) ev.get("total")).longValue();
        out.put("created", total);
        out.put("autofilled", auto);
        out.put("autofillPct", total == 0 ? null : Math.round(auto * 1000.0 / total) / 10.0);
        out.put("contributionsByDay", jdbc.queryForList("SELECT to_char(created_at, 'YYYY-MM-DD') AS day, count(*) AS n FROM master_contributions "
                + "WHERE created_at > now() - make_interval(days => ?) GROUP BY 1 ORDER BY 1", d));
        out.put("approvedFromStores", jdbc.queryForObject("SELECT count(*) FROM master_products WHERE source = 'TIENDAS' AND status = 'ACTIVO'", Long.class));
        out.put("fromOpenFoodFactsLive", jdbc.queryForObject("SELECT count(*) FROM master_products WHERE live_lookup AND status = 'ACTIVO'", Long.class));
        out.put("fromOpenFoodFactsLivePeriod", jdbc.queryForObject("SELECT count(*) FROM master_products WHERE live_lookup "
                + "AND created_at > now() - make_interval(days => ?)", Long.class, d));
        out.put("pendingCodesFilled", jdbc.queryForObject("SELECT count(*) FROM master_contributions WHERE kind = 'CODIGO_PENDIENTE' AND status = 'APLICADO'", Long.class));
        // Faltantes priorizados: los más escaneados que siguen sin estar, con cuántas tiendas distintas los buscaron (Fase 8).
        out.put("topMisses", jdbc.queryForList("SELECT mm.barcode, mm.misses, mm.last_at AS \"lastAt\", "
                + "(SELECT count(*) FROM master_miss_tenants t WHERE t.barcode = mm.barcode) AS stores FROM master_misses mm "
                + "WHERE mm.misses > 0 AND NOT EXISTS (SELECT 1 FROM master_products m WHERE m.barcode = mm.barcode AND m.status = 'ACTIVO') "
                + "ORDER BY stores DESC, mm.misses DESC, mm.last_at DESC LIMIT 30"));
        // Cobertura por semana: % de escaneos en "Nuevo producto" que se encontraron (meta 85 %).
        out.put("coverage", jdbc.queryForList("""
                SELECT to_char(date_trunc('week', day), 'YYYY-MM-DD') AS week, sum(found_base) AS "foundBase", sum(found_off) AS "foundOff",
                       sum(not_found) AS "notFound",
                       round(100.0 * sum(found_base + found_off) / nullif(sum(found_base + found_off + not_found), 0), 1) AS pct
                FROM master_scan_days WHERE day > current_date - 84 GROUP BY 1 ORDER BY 1"""));
        // Por fuente: productos en la base y qué pasó con los aportes de cada origen.
        out.put("bySource", jdbc.queryForList("""
                SELECT coalesce(origin, 'ARCHIVO') AS origin, count(*) FILTER (WHERE status = 'ACTIVO') AS active,
                       count(*) FILTER (WHERE status = 'EN_REVISION') AS review, count(*) FILTER (WHERE status = 'RECHAZADO') AS rejected
                FROM master_products GROUP BY 1 ORDER BY 2 DESC"""));
        out.put("contributionsBySource", jdbc.queryForList("""
                SELECT origin, count(*) AS total, count(*) FILTER (WHERE status = 'APLICADO') AS applied,
                       count(*) FILTER (WHERE status = 'PENDIENTE') AS pending, count(*) FILTER (WHERE status = 'RECHAZADO') AS rejected
                FROM master_contributions GROUP BY origin ORDER BY total DESC"""));
        out.put("capsNames", jdbc.queryForObject("SELECT count(*) FROM master_products WHERE status = 'ACTIVO' AND display_name ~ '[A-Za-z]' "
                + "AND (display_name = upper(display_name) OR display_name = lower(display_name))", Long.class));
        out.put("sharedPhotos", jdbc.queryForObject("SELECT count(*) FROM master_photos WHERE status = 'ACTIVO'", Long.class));
        out.put("versions", jdbc.queryForList("SELECT version, rows, loaded_at AS \"loadedAt\" FROM master_catalog_versions ORDER BY version DESC"));
        return out;
    }

    /** Lo que está en revisión, con los nombres que propusieron las tiendas (sin decir cuáles). */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> reviewQueue() {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT m.id, m.barcode, m.display_name AS "displayName", m.brand, m.unit, m.category, m.confirmations, m.created_at AS "createdAt"
                FROM master_products m WHERE m.status = 'EN_REVISION' ORDER BY m.confirmations DESC, m.created_at LIMIT 200""");
        for (Map<String, Object> r : rows) {
            r.put("proposals", jdbc.queryForList("SELECT name, count(*) AS stores FROM master_contributions WHERE barcode = ? "
                    + "AND kind IN ('NUEVO', 'CODIGO_ALTERNO') GROUP BY name ORDER BY count(*) DESC LIMIT 8", r.get("barcode")));
        }
        return rows;
    }

    /** Códigos con nombres muy distintos entre tiendas, y nombres iguales con varios códigos. */
    @Transactional(readOnly = true)
    public Map<String, Object> conflicts() {
        List<Map<String, Object>> codeConflicts = new ArrayList<>();
        for (String code : jdbc.queryForList("SELECT barcode FROM master_contributions WHERE kind = 'NUEVO' AND status = 'PENDIENTE' "
                + "GROUP BY barcode HAVING count(DISTINCT name_search) > 1 LIMIT 200", String.class)) {
            List<String> names = jdbc.queryForList("SELECT DISTINCT name FROM master_contributions WHERE barcode = ? AND kind = 'NUEVO'", String.class, code);
            double min = 1;
            for (int i = 0; i < names.size(); i++)
                for (int j = i + 1; j < names.size(); j++) min = Math.min(min, MasterText.similarity(names.get(i), names.get(j)));
            if (min < MasterContributionService.SIMILAR) codeConflicts.add(Map.of("barcode", code, "names", names));
        }
        List<Map<String, Object>> sameName = jdbc.queryForList("""
                SELECT name_search AS "nameSearch", min(display_name) AS "displayName", count(*) AS n,
                       string_agg(coalesce(barcode, internal_code, '-'), ', ' ORDER BY id) AS codes, array_agg(id ORDER BY id) AS ids
                FROM master_products WHERE status = 'ACTIVO' GROUP BY name_search HAVING count(*) > 1 ORDER BY count(*) DESC LIMIT 100""");
        sameName.forEach(r -> {
            Object ids = r.get("ids");
            try {
                if (ids instanceof java.sql.Array a) r.put("ids", Arrays.asList((Object[]) a.getArray()));
            } catch (java.sql.SQLException e) {
                r.put("ids", List.of());
            }
        });
        return Map.of("codes", codeConflicts, "sameName", sameName);
    }

    /** Correcciones de nombre que propusieron las tiendas para productos que ya están activos. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> corrections() {
        return jdbc.queryForList("""
                SELECT m.id, m.barcode, m.display_name AS "current", c.name AS proposed, count(DISTINCT c.tenant_id) AS stores
                FROM master_contributions c JOIN master_products m ON m.id = c.master_id
                WHERE c.kind = 'CORRECCION' AND c.status = 'PENDIENTE'
                GROUP BY m.id, m.barcode, m.display_name, c.name ORDER BY count(DISTINCT c.tenant_id) DESC, m.id LIMIT 200""");
    }

    @Transactional
    public void applyCorrection(Long masterId, String proposed, boolean accept) {
        if (accept) {
            String n = MasterText.blank(proposed);
            if (n == null || n.length() > 200) throw ApiException.field("name", "nombre no válido");
            jdbc.update("UPDATE master_products SET display_name = ?, name = ?, name_search = ?, updated_at = now() WHERE id = ?",
                    n, n, MasterText.fold(n), masterId);
        }
        jdbc.update("UPDATE master_contributions SET status = ? WHERE master_id = ? AND kind = 'CORRECCION' AND status = 'PENDIENTE' AND name = ?",
                accept ? "APLICADO" : "RECHAZADO", masterId, proposed);
    }

    /** Buscar en toda la base (cualquier estado), paginado. */
    @Transactional(readOnly = true)
    public Map<String, Object> items(String q, String status, int page, int size) {
        List<Object> args = new ArrayList<>();
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        if (status != null && !status.isBlank()) {
            where.append(" AND m.status = ?");
            args.add(status);
        }
        String term = MasterText.fold(q == null ? "" : q);
        if (!term.isEmpty()) {
            where.append(" AND (m.name_search LIKE ? OR m.barcode = ? OR m.internal_code = ?)");
            args.add("%" + MasterText.like(term) + "%");
            args.add(term);
            args.add(term);
        }
        Long total = jdbc.queryForObject("SELECT count(*) FROM master_products m" + where, Long.class, args.toArray());
        List<Object> a2 = new ArrayList<>(args);
        a2.add(Math.min(Math.max(size, 1), 100));
        a2.add(Math.max(page, 0) * (long) Math.min(Math.max(size, 1), 100));
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT m.id, m.barcode, m.internal_code AS \"internalCode\", m.code_type AS \"codeType\", "
                + "m.display_name AS \"displayName\", m.brand, m.quantity, m.unit, m.category, m.source, m.status, m.uses, m.confirmations "
                + "FROM master_products m" + where + " ORDER BY m.uses DESC, m.display_name LIMIT ? OFFSET ?", a2.toArray());
        return Map.of("items", rows, "total", total == null ? 0 : total);
    }

    public record ItemUpdate(String displayName, String brand, String quantity, String unit, String category, String status, String barcode) {
    }

    /** Fase 8: arregla los nombres en MAYÚSCULAS o minúsculas sostenidas ("ATUN LOMITOS" → "Atun Lomitos"). */
    @Transactional
    public int fixCaps() {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT id, display_name FROM master_products WHERE status <> 'RECHAZADO' "
                + "AND display_name ~ '[A-Za-z]' AND (display_name = upper(display_name) OR display_name = lower(display_name))");
        for (Map<String, Object> r : rows) {
            String d = MasterCategorizer.displayName((String) r.get("display_name"), null, null);
            jdbc.update("UPDATE master_products SET display_name = ?, name_search = ?, updated_at = now() WHERE id = ?", d, MasterText.fold(d), r.get("id"));
        }
        return rows.size();
    }

    /** Fase 6: fotos que compartieron las tiendas (las más nuevas primero), para quitar las malas. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> photos(String status) {
        return jdbc.queryForList("SELECT ph.id, ph.barcode, ph.data, ph.status, ph.created_at AS \"createdAt\", m.display_name AS \"displayName\" "
                + "FROM master_photos ph LEFT JOIN master_products m ON m.barcode = ph.barcode AND m.status <> 'RECHAZADO' "
                + "WHERE ph.status = ? ORDER BY ph.id DESC LIMIT 60", status == null ? "ACTIVO" : status);
    }

    @Transactional
    public void setPhotoStatus(Long id, String status) {
        if (!Set.of("ACTIVO", "RECHAZADO").contains(status)) throw ApiException.field("status", "estado no válido");
        if (jdbc.update("UPDATE master_photos SET status = ? WHERE id = ?", status, id) == 0) throw ApiException.notFound("No existe");
    }

    @Transactional
    public void update(Long id, ItemUpdate u) {
        List<Map<String, Object>> cur = jdbc.queryForList("SELECT id, barcode, code_type FROM master_products WHERE id = ?", id);
        if (cur.isEmpty()) throw ApiException.notFound("No existe");
        if (u.status() != null && !Set.of("ACTIVO", "EN_REVISION", "RECHAZADO").contains(u.status())) {
            throw ApiException.field("status", "estado no válido");
        }
        if (u.unit() != null && !Set.of("UNIDAD", "KILOGRAMO", "GRAMO", "LITRO", "MILILITRO", "METRO", "LIBRA").contains(u.unit())) {
            throw ApiException.field("unit", "unidad no válida");
        }
        String barcode = MasterText.blank(u.barcode());
        if (barcode != null) {
            if (!MasterText.isBarcode(barcode)) throw ApiException.field("barcode", "código de barras no válido");
            Integer taken = jdbc.queryForObject("SELECT count(*) FROM master_products WHERE barcode = ? AND id <> ? AND status <> 'RECHAZADO'",
                    Integer.class, barcode, id);
            if (taken != null && taken > 0) throw ApiException.field("barcode", "ese código ya está en otro producto");
        }
        String name = MasterText.blank(u.displayName());
        jdbc.update("""
                UPDATE master_products SET
                    display_name = coalesce(?, display_name), name = coalesce(?, name), name_search = coalesce(?, name_search),
                    brand = coalesce(?, brand), quantity = coalesce(?, quantity), unit = coalesce(?, unit),
                    category = coalesce(?, category), status = coalesce(?, status),
                    owner_tenant_id = CASE WHEN coalesce(?, status) = 'ACTIVO' THEN NULL ELSE owner_tenant_id END,
                    barcode = coalesce(?, barcode), code_type = CASE WHEN CAST(? AS varchar) IS NOT NULL THEN 'REAL' ELSE code_type END,
                    updated_at = now()
                WHERE id = ?""", name, name, name == null ? null : MasterText.fold(name), MasterText.blank(u.brand()),
                MasterText.blank(u.quantity()), u.unit(), MasterText.blank(u.category()), u.status(), u.status(), barcode, barcode, id);
        if ("ACTIVO".equals(u.status())) {
            jdbc.update("UPDATE master_contributions SET status = 'APLICADO', master_id = ? WHERE barcode = (SELECT barcode FROM master_products WHERE id = ?) "
                    + "AND kind IN ('NUEVO', 'CODIGO_ALTERNO') AND status = 'PENDIENTE'", id, id);
        } else if ("RECHAZADO".equals(u.status())) {
            jdbc.update("UPDATE master_contributions SET status = 'RECHAZADO' WHERE barcode = (SELECT barcode FROM master_products WHERE id = ?) "
                    + "AND kind IN ('NUEVO', 'CODIGO_ALTERNO') AND status = 'PENDIENTE'", id);
        }
    }

    /** Fusionar repetidos: {@code dropId} queda RECHAZADO; su uso se suma a {@code keepId}. */
    @Transactional
    public void merge(Long keepId, Long dropId) {
        if (Objects.equals(keepId, dropId)) throw ApiException.badRequest("Elige dos productos distintos");
        int n = jdbc.update("UPDATE master_products k SET uses = k.uses + d.uses, updated_at = now() FROM master_products d "
                + "WHERE k.id = ? AND d.id = ?", keepId, dropId);
        if (n == 0) throw ApiException.notFound("No existe");
        jdbc.update("UPDATE master_products SET status = 'RECHAZADO', updated_at = now() WHERE id = ?", dropId);
    }

    // ---------------- Llaves de la API pública (Fase 7) ----------------

    @Transactional(readOnly = true)
    public List<Map<String, Object>> apiKeys() {
        return jdbc.queryForList("SELECT id, name, key_prefix AS \"prefix\", daily_limit AS \"dailyLimit\", active, last_used_at AS \"lastUsedAt\", "
                + "created_at AS \"createdAt\" FROM master_api_keys ORDER BY id");
    }

    /** Devuelve la llave completa UNA sola vez; se guarda solo su hash. */
    @Transactional
    public Map<String, Object> createApiKey(String name, Integer dailyLimit) {
        String n = MasterText.blank(name);
        if (n == null || n.length() > 80) throw ApiException.field("name", "ponle un nombre (máx. 80)");
        byte[] raw = new byte[24];
        new SecureRandom().nextBytes(raw);
        String key = "ecx_cat_" + Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        int limit = dailyLimit == null ? 5000 : Math.max(10, Math.min(dailyLimit, 1_000_000));
        Long id = jdbc.queryForObject("INSERT INTO master_api_keys (name, key_hash, key_prefix, daily_limit) VALUES (?, ?, ?, ?) RETURNING id",
                Long.class, n, sha256(key), key.substring(0, 12), limit);
        return Map.of("id", id, "key", key, "dailyLimit", limit);
    }

    @Transactional
    public void setApiKeyActive(Long id, boolean active) {
        if (jdbc.update("UPDATE master_api_keys SET active = ? WHERE id = ?", active, id) == 0) throw ApiException.notFound("No existe");
    }

    /** Valida una llave pública: devuelve {id, dailyLimit} o vacío. */
    Optional<long[]> checkApiKey(String key) {
        if (key == null || !key.startsWith("ecx_cat_") || key.length() > 80) return Optional.empty();
        List<long[]> r = jdbc.query("SELECT id, daily_limit FROM master_api_keys WHERE key_hash = ? AND active",
                (rs, i) -> new long[]{rs.getLong(1), rs.getLong(2)}, sha256(key));
        if (r.isEmpty()) return Optional.empty();
        jdbc.update("UPDATE master_api_keys SET last_used_at = now() WHERE id = ?", r.get(0)[0]);
        return Optional.of(r.get(0));
    }

    static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
