package com.tiendaposs.mastercatalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.tiendaposs.auth.RateLimiter;
import com.tiendaposs.mastercatalog.MasterCatalogService.MasterItem;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Fase 4 de PLAN_FUENTES_CATALOGO: si la base de Ecomerxio trae pocas sugerencias para lo que se escribió en el campo Nombre,
 * se busca en Open Food Facts: primero lo vendido en Colombia y luego en países vecinos. Los resultados vienen SIN id
 * (status "OPEN_FOOD_FACTS"): al elegir uno, la app pide el código y la consulta por código lo guarda en la base.
 * Tope de 8 búsquedas por minuto en todo el servidor (Open Food Facts permite 10) y memoria de 1 día por búsqueda.
 */
@Service
public class MasterOffSearchService {

    static final int PER_MINUTE = 8;
    private static final long TTL_MS = 86_400_000L;
    private static final String NEIGHBORS = "countries:(\"en:ecuador\" OR \"en:venezuela\" OR \"en:peru\" OR \"en:panama\" OR \"en:mexico\")";

    private final MasterOffClient client;
    private final RateLimiter limiter;
    private final JdbcTemplate jdbc;
    private final boolean enabled;
    private final Map<String, Object[]> cache = Collections.synchronizedMap(new LinkedHashMap<>(300, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Object[]> e) {
            return size() > 300;
        }
    });

    public MasterOffSearchService(MasterOffClient client, RateLimiter limiter, JdbcTemplate jdbc,
                                  @Value("${app.master-catalog.off-lookup-enabled:true}") boolean enabled) {
        this.client = client;
        this.limiter = limiter;
        this.jdbc = jdbc;
        this.enabled = enabled;
    }

    @SuppressWarnings("unchecked")
    public List<MasterItem> search(String q, int limit) {
        if (!enabled || limit <= 0) return List.of();
        // Solo letras, números y espacios: nada de sintaxis Lucene que venga del usuario.
        String terms = MasterText.fold(q).replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim();
        if (terms.length() < 3) return List.of();
        Object[] hit = cache.get(terms);
        List<MasterItem> all;
        if (hit != null && System.currentTimeMillis() - (long) hit[0] < TTL_MS) {
            all = (List<MasterItem>) hit[1];
        } else {
            if (!limiter.tryAcquire("off-search", "global", PER_MINUTE, 60)) return List.of();
            all = new ArrayList<>();
            Set<String> codes = new HashSet<>();
            collect(client.search("(" + terms + ") AND countries:\"en:colombia\"", 1, 10, null), all, codes);
            if (all.size() < 5 && limiter.tryAcquire("off-search", "global", PER_MINUTE, 60)) {
                collect(client.search("(" + terms + ") AND " + NEIGHBORS, 1, 10, null), all, codes);
            }
            cache.put(terms, new Object[]{System.currentTimeMillis(), all});
        }
        // Lo que ya está en la base sale en las sugerencias normales: no se repite.
        List<MasterItem> out = new ArrayList<>();
        for (MasterItem i : all) {
            Integer n = jdbc.queryForObject("SELECT count(*) FROM master_products WHERE barcode = ? AND status <> 'RECHAZADO'", Integer.class, i.barcode());
            if (n != null && n == 0) out.add(i);
            if (out.size() >= limit) break;
        }
        return out;
    }

    private static void collect(Optional<JsonNode> res, List<MasterItem> out, Set<String> codes) {
        if (res.isEmpty()) return;
        for (JsonNode h : res.get().path("hits")) {
            String code = h.path("code").asText("");
            String name = h.path("product_name_es").asText("");
            if (name.isBlank()) name = h.path("product_name").asText("");
            if (!MasterText.validGtin(code) || !MasterText.usefulName(name) || !codes.add(code)) continue;
            JsonNode b = h.path("brands");
            String brand = b.isArray() && b.size() > 0 ? tag(b.get(0).asText()) : null;
            String quantity = MasterText.blank(h.path("quantity").asText(""));
            List<String> tags = new ArrayList<>();
            h.path("categories").forEach(t -> tags.add(t.asText()));
            String display = MasterCategorizer.displayName(name.trim(), brand, quantity);
            out.add(new MasterItem(null, code, null, "REAL", name.trim(), display, brand, quantity, "UNIDAD",
                    MasterCategorizer.categorize("OFF", name, tags), "OFF", "OPEN_FOOD_FACTS", null, null, null));
        }
    }

    private static String tag(String t) {
        String s = (t.contains(":") ? t.substring(t.indexOf(':') + 1) : t).replace('-', ' ').trim();
        if (s.isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        for (String w : s.split(" ")) if (!w.isEmpty()) sb.append(sb.length() > 0 ? " " : "").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        return sb.toString();
    }
}
