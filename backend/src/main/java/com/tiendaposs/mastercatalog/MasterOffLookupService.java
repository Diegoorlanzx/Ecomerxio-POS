package com.tiendaposs.mastercatalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.tiendaposs.auth.RateLimiter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Cuando una tienda escanea un código que NO está en el catálogo maestro, se pregunta en vivo a Open Food Facts
 * (alimentos, luego aseo y belleza, luego hogar: las tres a la vez). Si aparece, se clasifica con las mismas reglas de la
 * base y se GUARDA en el catálogo maestro como activo: la siguiente tienda que lo escanee lo encuentra sin preguntar.
 * Si no aparece, el código queda marcado unos días para no repetir la consulta en cada escaneo.
 * Sin llamadas HTTP dentro de transacciones (no retiene conexiones de la base mientras espera).
 * Se apaga con {@code app.master-catalog.off-lookup-enabled=false}.
 */
@Service
public class MasterOffLookupService {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(MasterOffLookupService.class);
    /** Open Food Facts permite 100 lecturas de producto por minuto; se deja margen. */
    static final int PER_MINUTE = 80;
    /** Días que no se vuelve a preguntar por un código que Open Food Facts no tenía. */
    static final int RETRY_DAYS = 7;

    private record Source(String code, String host) {
    }

    private static final List<Source> SOURCES = List.of(new Source("OFF", "world.openfoodfacts.org"),
            new Source("OBF", "world.openbeautyfacts.org"), new Source("OPF", "world.openproductsfacts.org"));

    private final JdbcTemplate jdbc;
    private final MasterOffClient client;
    private final RateLimiter limiter;
    private final boolean enabled;

    public MasterOffLookupService(JdbcTemplate jdbc, MasterOffClient client, RateLimiter limiter,
                                  @Value("${app.master-catalog.off-lookup-enabled:true}") boolean enabled) {
        this.jdbc = jdbc;
        this.client = client;
        this.limiter = limiter;
        this.enabled = enabled;
    }

    /** true si lo encontró en Open Food Facts y quedó guardado en el catálogo maestro. */
    public boolean lookupAndSave(String barcode) {
        if (!enabled || !MasterText.validGtin(barcode)) return false;
        Integer recent = jdbc.queryForObject("SELECT count(*) FROM master_misses WHERE barcode = ? AND off_checked_at > now() - make_interval(days => ?)",
                Integer.class, barcode, RETRY_DAYS);
        if (recent != null && recent > 0) return false;
        // Tope global (todas las tiendas): por encima, se sigue como hoy (llenar a mano) sin marcar el código como revisado.
        if (!limiter.tryAcquire("off-lookup", "global", PER_MINUTE, 60)) return false;

        Map<String, CompletableFuture<Optional<JsonNode>>> calls = new LinkedHashMap<>();
        for (Source s : SOURCES) calls.put(s.code(), CompletableFuture.supplyAsync(() -> client.product(s.host(), barcode)));
        String source = null;
        JsonNode product = null;
        for (Map.Entry<String, CompletableFuture<Optional<JsonNode>>> e : calls.entrySet()) {
            Optional<JsonNode> p;
            try {
                p = e.getValue().get(7, TimeUnit.SECONDS);
            } catch (Exception ex) {
                p = Optional.empty();
            }
            if (p.isPresent() && !name(p.get()).isBlank()) {
                source = e.getKey();
                product = p.get();
                break;
            }
        }
        if (product == null) {
            jdbc.update("""
                    INSERT INTO master_misses (barcode, misses, off_checked_at) VALUES (?, 0, now())
                    ON CONFLICT (barcode) DO UPDATE SET off_checked_at = now()""", barcode);
            return false;
        }
        return saveFromOff(source, product, barcode, "OFF_VIVO");
    }

    /**
     * Guarda en el catálogo maestro un producto de Open Food Facts (de la API de producto o de un resultado de búsqueda: las
     * marcas y categorías vienen como texto o como lista). {@code origin}: OFF_VIVO (al escanear), OFF_SYNC (semanal) u
     * OFF_BUSQUEDA (elegido en el buscador por nombre). Devuelve true si quedó (o ya estaba) activo.
     */
    public boolean saveFromOff(String source, JsonNode product, String barcode, String origin) {
        if (!MasterText.validGtin(barcode)) return false;
        String name = name(product);
        if (!MasterText.usefulName(name)) return false;
        JsonNode brands = product.path("brands");
        String brand = brands.isArray() ? (brands.size() > 0 ? cleanTag(brands.get(0).asText("")) : null) : firstBrand(brands.asText(""));
        String quantity = MasterText.blank(product.path("quantity").asText(""));
        List<String> tags = new ArrayList<>();
        product.path("categories_tags").forEach(t -> tags.add(t.asText()));
        if (tags.isEmpty()) product.path("categories").forEach(t -> tags.add(t.asText()));
        String display = MasterCategorizer.displayName(name, brand, quantity);
        String category = MasterCategorizer.categorize(source, name, tags);
        String photo = product.path("image_front_url").asText(product.path("image_front_small_url").asText(""));
        try {
            // dataset_key B:código, igual que las filas del archivo: si una versión futura del archivo trae el código, lo actualiza
            // en vez de duplicarlo.
            int n = jdbc.update("""
                    INSERT INTO master_products (barcode, code_type, name, display_name, name_search, brand, quantity, unit, category, source,
                                                 status, photo_url, dataset_key, live_lookup, origin, in_colombia)
                    VALUES (?, 'REAL', ?, ?, ?, ?, ?, 'UNIDAD', ?, ?, 'ACTIVO', ?, ?, ?, ?, ?)
                    ON CONFLICT DO NOTHING""",
                    barcode, cut(name, 200), cut(display, 200), cut(MasterText.fold(display), 400), cut(brand, 100), cut(quantity, 60),
                    cut(category, 80), source, photo.isBlank() ? null : cut(photo, 400), "B:" + barcode, !"OFF_SYNC".equals(origin), origin,
                    inColombia(product, barcode, origin));
            return n > 0 || exists(barcode);
        } catch (Exception e) {
            // Otra tienda lo guardó al mismo tiempo (índice único): igual quedó en la base.
            log.debug("No se guardó {} desde Open Food Facts: {}", barcode, e.toString());
            return exists(barcode);
        }
    }

    /**
     * ¿Se vende en Colombia? Sí si Open Food Facts lo marca vendido en Colombia, si el código es 770 (GS1 Colombia) o si llegó en
     * la actualización semanal (que solo trae Colombia y productos 770). Si una tienda lo crea después, pasa a sí.
     */
    static boolean inColombia(JsonNode product, String barcode, String origin) {
        if ("OFF_SYNC".equals(origin) || barcode.startsWith("770")) return true;
        for (String f : new String[]{"countries_tags", "countries"}) {
            for (JsonNode c : product.path(f)) if (c.asText("").toLowerCase(Locale.ROOT).contains("colombia")) return true;
            if (product.path(f).isTextual() && product.path(f).asText("").toLowerCase(Locale.ROOT).contains("colombia")) return true;
        }
        return false;
    }

    /** "xx:la-soberana" → "La Soberana" (las marcas de la búsqueda vienen como etiquetas). */
    private static String cleanTag(String t) {
        String s = t.contains(":") ? t.substring(t.indexOf(':') + 1) : t;
        s = s.replace('-', ' ').trim();
        if (s.isEmpty()) return null;
        StringBuilder b = new StringBuilder();
        for (String w : s.split(" ")) if (!w.isEmpty()) b.append(b.length() > 0 ? " " : "").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        return b.toString();
    }

    private boolean exists(String barcode) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM master_products WHERE barcode = ? AND status = 'ACTIVO'", Integer.class, barcode);
        return n != null && n > 0;
    }

    private static String name(JsonNode p) {
        String n = p.path("product_name_es").asText("");
        if (n.isBlank()) n = p.path("product_name").asText("");
        if (n.isBlank()) n = p.path("generic_name_es").asText("");
        return n.replaceAll("\\s+", " ").trim();
    }

    private static String firstBrand(String brands) {
        String b = brands.split(",")[0].trim();
        return b.isEmpty() ? null : b;
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }
}
