package com.tiendaposs.mastercatalog;

import com.tiendaposs.catalog.CatalogDtos.CategoryRequest;
import com.tiendaposs.catalog.CatalogRepos.CategoryRepository;
import com.tiendaposs.catalog.CatalogService;
import com.tiendaposs.catalog.Category;
import com.tiendaposs.common.ApiException;
import com.tiendaposs.tenant.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Catálogo maestro para las tiendas (Fases 1, 2 y 8): buscar por código y por nombre, decir si el producto ya está
 * en la tienda, resolver la categoría ("Licores: Cervezas" → Licores › Cervezas) y la copia para usar sin internet.
 * Lo EN_REVISION (aporte aún sin aprobar) solo lo ve la tienda que lo aportó. Nunca hay precios aquí.
 */
@Service
public class MasterCatalogService {

    static final String COLS = "m.id, m.barcode, m.internal_code, m.code_type, m.name, m.display_name, m.brand, m.quantity, m.unit, "
            + "m.category, m.source, m.status, m.photo_url";
    /** Lo que ve una tienda: lo activo y lo que ella misma aportó y aún está en revisión. */
    static final String VISIBLE = "(m.status = 'ACTIVO' OR (m.status = 'EN_REVISION' AND m.owner_tenant_id = ?))";

    private final JdbcTemplate jdbc;
    private final CategoryRepository categories;
    private final CatalogService catalog;

    public MasterCatalogService(JdbcTemplate jdbc, CategoryRepository categories, CatalogService catalog) {
        this.jdbc = jdbc;
        this.categories = categories;
        this.catalog = catalog;
    }

    /** Un producto del catálogo maestro como lo ve la tienda. {@code inStore*}: si ya lo tiene (para no duplicarlo). */
    public record MasterItem(Long id, String barcode, String internalCode, String codeType, String name, String displayName,
                             String brand, String quantity, String unit, String category, String source, String status,
                             String photoUrl, Long inStoreProductId, String inStoreName) {
        MasterItem withStore(Long pid, String pname) {
            return new MasterItem(id, barcode, internalCode, codeType, name, displayName, brand, quantity, unit, category, source,
                    status, photoUrl, pid, pname);
        }
    }

    static final RowMapper<MasterItem> ROW = (rs, i) -> new MasterItem(rs.getLong("id"), rs.getString("barcode"),
            rs.getString("internal_code"), rs.getString("code_type"), rs.getString("name"), rs.getString("display_name"),
            rs.getString("brand"), rs.getString("quantity"), rs.getString("unit"), rs.getString("category"), rs.getString("source"),
            rs.getString("status"), rs.getString("photo_url"), null, null);

    /**
     * Busca por código de barras (o por código interno de fruver/carnes/sueltos). Si es un código de barras real que
     * no está, lo anota en {@code master_misses} (lo más pedido = lo que le falta a la base).
     */
    @Transactional
    public Optional<MasterItem> byCode(String raw, boolean countMiss) {
        Long t = TenantContext.require();
        String code = raw == null ? "" : raw.trim();
        if (code.isEmpty() || code.length() > 20) return Optional.empty();
        List<MasterItem> found = jdbc.query("SELECT " + COLS + " FROM master_products m WHERE m.barcode = ? AND " + VISIBLE, ROW, code, t);
        if (found.isEmpty() && code.matches("\\d{1,6}")) {
            found = jdbc.query("SELECT " + COLS + " FROM master_products m WHERE m.internal_code = ? AND m.status = 'ACTIVO'", ROW, code);
        }
        if (found.isEmpty()) {
            if (countMiss) recordMiss(code);
            return Optional.empty();
        }
        return Optional.of(markInStore(t, found).get(0));
    }

    /** Anota un código de barras escaneado que no se encontró (ni en la base ni en Open Food Facts). */
    @Transactional
    public void recordMiss(String raw) {
        String code = raw == null ? "" : raw.trim();
        if (!MasterText.isBarcode(code)) return;
        jdbc.update("""
                INSERT INTO master_misses (barcode) VALUES (?)
                ON CONFLICT (barcode) DO UPDATE SET misses = master_misses.misses + 1, last_at = now()""", code);
        Long t = TenantContext.get();
        if (t != null) jdbc.update("INSERT INTO master_miss_tenants (barcode, tenant_id) VALUES (?, ?) ON CONFLICT DO NOTHING", code, t);
        recordScan("not_found");
    }

    /** Cobertura diaria (Fase 8): {@code column} = found_base, found_off o not_found. */
    @Transactional
    public void recordScan(String column) {
        if (!Set.of("found_base", "found_off", "not_found").contains(column)) return;
        jdbc.update("INSERT INTO master_scan_days (day, " + column + ") VALUES (current_date, 1) "
                + "ON CONFLICT (day) DO UPDATE SET " + column + " = master_scan_days." + column + " + 1");
    }

    /**
     * Sugerencias para el campo Nombre: máximo {@code limit}. Todas las palabras escritas deben aparecer (al inicio de una
     * palabra; desde 3 letras también en medio). Primero lo que empieza con lo escrito, luego lo más usado por las tiendas.
     */
    @Transactional(readOnly = true)
    public List<MasterItem> search(String q, int limit) {
        Long t = TenantContext.require();
        return searchFor(t, q, limit, true);
    }

    List<MasterItem> searchFor(Long t, String q, int limit, boolean markStore) {
        String term = MasterText.fold(q == null ? "" : q);
        List<String> toks = MasterText.tokens(term);
        if (term.length() < 2 || toks.isEmpty()) return List.of();
        StringBuilder sql = new StringBuilder("SELECT " + COLS + " FROM master_products m WHERE ");
        List<Object> args = new ArrayList<>();
        if (t == null) sql.append("m.status = 'ACTIVO'");
        else {
            sql.append(VISIBLE);
            args.add(t);
        }
        if (term.matches("\\d{4,14}")) {
            // Escribieron un código: también sirve.
            sql.append(" AND (m.barcode LIKE ? OR m.internal_code = ? OR m.name_search LIKE ?)");
            args.add(term + "%");
            args.add(term);
            args.add("%" + term + "%");
        } else {
            for (String tok : toks.subList(0, Math.min(toks.size(), 6))) {
                String e = MasterText.like(tok);
                if (tok.length() >= 3) {
                    sql.append(" AND m.name_search LIKE ?");
                    args.add("%" + e + "%");
                } else {
                    sql.append(" AND (m.name_search LIKE ? OR m.name_search LIKE ?)");
                    args.add(e + "%");
                    args.add("% " + e + "%");
                }
            }
        }
        String e = MasterText.like(term);
        // Primero lo que se vende en Colombia; luego lo que empieza con lo escrito; a igualdad, lo hecho en Colombia (770) y lo más usado.
        sql.append(" ORDER BY CASE WHEN m.in_colombia THEN 0 ELSE 1 END, CASE WHEN m.name_search LIKE ? THEN 0 WHEN m.name_search LIKE ? THEN 1 ELSE 2 END, ")
                .append("CASE WHEN m.barcode LIKE '770%' THEN 0 ELSE 1 END, m.uses DESC, ")
                .append("CASE m.code_type WHEN 'REAL' THEN 0 WHEN 'INTERNO' THEN 1 ELSE 2 END, length(m.display_name), m.id LIMIT ?");
        args.add(e + "%");
        args.add("% " + e + "%");
        args.add(Math.max(1, Math.min(limit, 20)));
        List<MasterItem> items = jdbc.query(sql.toString(), ROW, args.toArray());
        return markStore && t != null ? markInStore(t, items) : items;
    }

    /** Marca los que la tienda ya tiene: mismo código de barras, o mismo nombre (sin tildes ni mayúsculas). */
    private List<MasterItem> markInStore(Long t, List<MasterItem> items) {
        if (items.isEmpty()) return items;
        Map<String, Object[]> byCode = new HashMap<>();
        List<String> codes = items.stream().map(MasterItem::barcode).filter(Objects::nonNull).toList();
        if (!codes.isEmpty()) {
            String in = String.join(",", Collections.nCopies(codes.size(), "?"));
            List<Object> a = new ArrayList<>();
            a.add(t);
            a.addAll(codes);
            jdbc.query("SELECT pr.barcode, p.id, p.name FROM product_presentations pr JOIN products p ON p.id = pr.product_id "
                    + "WHERE pr.tenant_id = ? AND pr.active AND pr.barcode IN (" + in + ")", rs -> {
                byCode.put(rs.getString(1), new Object[]{rs.getLong(2), rs.getString(3)});
            }, a.toArray());
        }
        Map<String, Object[]> byName = new HashMap<>();
        List<String> names = items.stream().map(i -> MasterText.fold(i.displayName())).toList();
        String in = String.join(",", Collections.nCopies(names.size(), "?"));
        List<Object> a = new ArrayList<>();
        a.add(t);
        a.addAll(names);
        jdbc.query("SELECT translate(lower(p.name), 'áéíóúüñ', 'aeiouun'), p.id, p.name FROM products p "
                + "WHERE p.tenant_id = ? AND translate(lower(p.name), 'áéíóúüñ', 'aeiouun') IN (" + in + ")", rs -> {
            byName.put(rs.getString(1), new Object[]{rs.getLong(2), rs.getString(3)});
        }, a.toArray());
        List<MasterItem> out = new ArrayList<>();
        for (MasterItem i : items) {
            Object[] hit = i.barcode() != null ? byCode.get(i.barcode()) : null;
            if (hit == null) hit = byName.get(MasterText.fold(i.displayName()));
            out.add(hit == null ? i : i.withStore((Long) hit[0], (String) hit[1]));
        }
        return out;
    }

    public record CategoryRef(Long id, String name) {
    }

    /**
     * Busca o crea en la tienda la categoría del catálogo maestro. "Licores: Cervezas" → categoría "Licores" con
     * subcategoría "Cervezas" (el POS maneja dos niveles); "Lácteos" → categoría de primer nivel.
     */
    @Transactional
    public CategoryRef resolveCategory(String path) {
        Long t = TenantContext.require();
        String p = MasterText.blank(path);
        if (p == null || p.length() > 80) throw ApiException.field("category", "categoría no válida");
        String[] parts = p.split(":\\s*", 2);
        String parentName = parts[0].trim();
        Long parentId = findOrCreate(t, parentName, null);
        if (parts.length == 1 || parts[1].isBlank()) return new CategoryRef(parentId, parentName);
        String child = parts[1].trim();
        return new CategoryRef(findOrCreate(t, child, parentId), parentName + " › " + child);
    }

    private Long findOrCreate(Long t, String name, Long parentId) {
        Optional<Category> existing = categories.findByName(t, name, parentId);
        if (existing.isPresent()) return existing.get().id;
        // Sin tildes: "Lacteos" de la tienda sirve para "Lácteos".
        for (Category c : categories.findByTenantIdOrderBySortOrderAscNameAsc(t)) {
            if (Objects.equals(c.parentId, parentId) && MasterText.fold(c.name).equals(MasterText.fold(name))) return c.id;
        }
        return catalog.saveCategory(null, new CategoryRequest(name, parentId, null, null, true)).id();
    }

    /** Fase 8: copia para buscar sin internet (lo activo con código real o interno). Compacta: listas en vez de objetos. */
    @Transactional(readOnly = true)
    public Map<String, Object> snapshot() {
        Integer version = jdbc.queryForObject("SELECT coalesce(max(version), 0) FROM master_catalog_versions", Integer.class);
        Long approved = jdbc.queryForObject("SELECT count(*) FROM master_products WHERE source = 'TIENDAS' AND status = 'ACTIVO'", Long.class);
        List<List<Object>> rows = jdbc.query("""
                SELECT m.id, m.barcode, m.internal_code, m.display_name, m.brand, m.quantity, m.unit, m.category
                FROM master_products m WHERE m.status = 'ACTIVO' AND m.code_type <> 'PENDIENTE'
                ORDER BY m.uses DESC, m.id""", (rs, i) -> Arrays.asList(rs.getLong(1), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8)));
        // La versión cambia cuando se carga un archivo nuevo o se aprueban aportes: así el equipo sabe si actualizar.
        return Map.of("version", version + "." + approved, "fields",
                List.of("id", "barcode", "internalCode", "displayName", "brand", "quantity", "unit", "category"), "rows", rows);
    }

    /** Créditos que la licencia ODbL de Open Food Facts pide mostrar. */
    public static final String ATTRIBUTION = "Datos de productos: Open Food Facts y colaboradores (ODbL) y tiendas de Ecomerxio";
}
