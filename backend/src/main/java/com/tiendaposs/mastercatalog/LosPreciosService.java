package com.tiendaposs.mastercatalog;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.*;

/**
 * Los Precios como fuente del catálogo maestro. Solo se toman nombre, marca, tamaño y código de barras: los precios que trae la
 * API se IGNORAN (no se guardan ni se muestran; decisión del usuario). Sin la clave {@code LOSPRECIOS_API_KEY} no hace nada.
 * <ul>
 *   <li>{@link #lookupAndSave}: cuando un código escaneado no está en la base ni en Open Food Facts.</li>
 *   <li>{@link #sync}: tarea semanal que recorre los catálogos de las tiendas de Los Precios (D1, Ara, Carulla…).</li>
 * </ul>
 * Lo que entra queda ACTIVO con origen LOSPRECIOS y dataset_key B:código (una versión futura del archivo lo actualiza, no lo duplica).
 */
@Service
public class LosPreciosService {

    static final int RETRY_DAYS = 14;
    /** Páginas máximas por tienda en cada corrida semanal (1 consulta por segundo: ~10 minutos por cada 600 páginas). */
    static final int MAX_PAGES_PER_STORE = 200;

    private final JdbcTemplate jdbc;
    private final LosPreciosClient client;

    public LosPreciosService(JdbcTemplate jdbc, LosPreciosClient client) {
        this.jdbc = jdbc;
        this.client = client;
    }

    public boolean configured() {
        return client.configured();
    }

    /** true si Los Precios lo tenía y quedó guardado (o ya estaba) en la base. */
    public boolean lookupAndSave(String barcode) {
        if (!client.configured() || !MasterText.validGtin(barcode)) return false;
        Integer recent = jdbc.queryForObject("SELECT count(*) FROM master_misses WHERE barcode = ? AND lp_checked_at > now() - make_interval(days => ?)",
                Integer.class, barcode, RETRY_DAYS);
        if (recent != null && recent > 0) return false;
        Optional<JsonNode> item = client.item(barcode, null);
        if (item.isPresent() && save(item.get(), barcode)) return true;
        jdbc.update("""
                INSERT INTO master_misses (barcode, misses, lp_checked_at) VALUES (?, 0, now())
                ON CONFLICT (barcode) DO UPDATE SET lp_checked_at = now()""", barcode);
        return false;
    }

    /**
     * Guarda un ítem de Los Precios ({Producto, Marca, Tamaño, Unidad, CódigoEAN13, …}). Si el ítem no trae código, se usa
     * {@code barcode} (el que se consultó). Ignora precios e imágenes.
     */
    boolean save(JsonNode it, String barcode) {
        String code = it.path("CódigoEAN13").asText("");
        if (code.isBlank() || "null".equals(code)) code = barcode == null ? "" : barcode;
        code = code.trim();
        // EAN-8 convertidos por Los Precios a 13 dígitos (9999 + código + control) → se guarda el EAN-8 original.
        if (code.length() == 13 && code.startsWith("9999")) code = code.substring(4, 12);
        if (!MasterText.validGtin(code)) return false;
        String product = MasterText.cleanName(it.path("Producto").asText(""));
        if (!MasterText.usefulName(product)) return false;
        String brand = MasterText.blank(it.path("Marca").asText(""));
        if ("null".equalsIgnoreCase(brand)) brand = null;
        String quantity = quantity(it.path("Tamaño"), it.path("Unidad").asText(""));
        String complement = MasterText.blank(it.path("Complemento").asText(""));
        String name = complement == null || "null".equals(complement) ? product : product + " " + complement;
        String display = MasterCategorizer.displayName(name, brand, quantity);
        String category = MasterCategorizer.categorize("OFF", name, List.of());
        try {
            int n = jdbc.update("""
                    INSERT INTO master_products (barcode, code_type, name, display_name, name_search, brand, quantity, unit, category, source,
                                                 status, dataset_key, origin, source_label)
                    VALUES (?, 'REAL', ?, ?, ?, ?, ?, 'UNIDAD', ?, 'LOSPRECIOS', 'ACTIVO', ?, 'LOSPRECIOS', 'Los Precios (losprecios.co)')
                    ON CONFLICT DO NOTHING""",
                    code, cut(name, 200), cut(display, 200), cut(MasterText.fold(display), 400), cut(brand, 100), cut(quantity, 60),
                    cut(category, 80), "B:" + code);
            if (n > 0) return true;
        } catch (Exception ignored) {
            // índice único: otra consulta lo guardó al mismo tiempo
        }
        Integer has = jdbc.queryForObject("SELECT count(*) FROM master_products WHERE barcode = ? AND status = 'ACTIVO'", Integer.class, code);
        return has != null && has > 0;
    }

    /** 1000 + "g" → "1000 g"; 1000 + "ml" → "1000 ml"; 1.5 + "L" → "1.5 L". */
    static String quantity(JsonNode size, String unit) {
        if (size == null || size.isMissingNode() || size.isNull()) return null;
        BigDecimal v;
        try {
            v = new BigDecimal(size.asText()).stripTrailingZeros();
        } catch (Exception e) {
            return null;
        }
        if (v.signum() <= 0) return null;
        String u = unit == null || "null".equals(unit) ? "" : unit.trim();
        return (v.toPlainString() + " " + u).trim();
    }

    /** Tarea semanal: recorre los catálogos de las tiendas de Los Precios y guarda los ítems con código de barras que falten. */
    String sync() {
        if (!client.configured()) return "sin clave de Los Precios (LOSPRECIOS_API_KEY)";
        Optional<JsonNode> list = client.stores(null);
        if (list.isEmpty()) return "Los Precios no respondió";
        JsonNode stores = list.get().isArray() ? list.get() : list.get().path("Tiendas");
        int added = 0, seen = 0, storesSeen = 0;
        Set<Long> done = new HashSet<>();
        for (JsonNode s : stores) {
            long id = s.path("ID").asLong(0);
            if (id <= 0 || !done.add(id)) continue;
            storesSeen++;
            for (int page = 1; page <= MAX_PAGES_PER_STORE; page++) {
                Optional<JsonNode> res = client.store(id, null, page);
                if (res.isEmpty()) break;
                JsonNode items = res.get().path("Ítems");
                if (!items.isArray() || items.isEmpty()) break;
                for (JsonNode it : items) {
                    seen++;
                    String code = it.path("CódigoEAN13").asText("");
                    if (code.isBlank() || "null".equals(code)) continue;
                    Integer has = jdbc.queryForObject("SELECT count(*) FROM master_products WHERE barcode = ?", Integer.class, code.trim());
                    if (has != null && has == 0 && save(it, null)) added++;
                }
            }
        }
        return added + " productos nuevos de " + seen + " revisados en " + storesSeen + " tiendas";
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }
}
