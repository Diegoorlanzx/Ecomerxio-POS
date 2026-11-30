package com.tiendaposs.mastercatalog;

import com.tiendaposs.common.ApiException;
import com.tiendaposs.settings.SettingsService;
import com.tiendaposs.tenant.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Fase 4: la base aprende de las tiendas. Cuando una tienda crea un producto desde la ventana de crear producto, la app
 * avisa aquí ({@link #recordCreation}). Se guarda SOLO el código, el nombre, la marca, la unidad y la categoría (nunca precio,
 * costo, stock ni datos de la tienda) y, cuando varias tiendas coinciden, el producto pasa al catálogo de todos.
 *
 * <ul>
 *   <li>Código nuevo: queda EN_REVISION (solo lo ve quien lo aportó) hasta sumar {@link #APPROVE_POINTS} puntos de tiendas
 *       distintas con nombres parecidos. Tienda que paga = 1 punto; tienda en prueba = 0,5.</li>
 *   <li>Código para un licor "pendiente por escanear": con {@link #PENDING_POINTS} puntos la fila queda con código real.</li>
 *   <li>Mismo producto con otro código (la tienda lo dijo al elegir la sugerencia): se crea la fila con ese código.</li>
 *   <li>Si la tienda nombra muy distinto un código que ya está, se anota como CORRECCION para el panel (no se aplica sola).</li>
 * </ul>
 */
@Service
public class MasterContributionService {

    static final double APPROVE_POINTS = 3.0;
    static final double PENDING_POINTS = 2.0;
    static final double SIMILAR = 0.6;
    static final int DAILY_LIMIT = 200;

    private final JdbcTemplate jdbc;
    private final SettingsService settings;

    public MasterContributionService(JdbcTemplate jdbc, SettingsService settings) {
        this.jdbc = jdbc;
        this.settings = settings;
    }

    /** {@code relation}: si eligió una sugerencia con otro código, MISMO (mismo producto, código nuevo) u OTRA (otra presentación). */
    public record CreatedRequest(Long productId, Long masterId, String relation) {
    }

    public record CreatedResult(String event, String contribution) {
    }

    @Transactional
    public CreatedResult recordCreation(CreatedRequest r) {
        Long t = TenantContext.require();
        if (r.productId() == null) throw ApiException.field("productId", "falta el producto");
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT p.name, p.brand, p.unit, c.name AS cat, pc.name AS parent, pr.barcode
                FROM products p
                LEFT JOIN categories c ON c.id = p.category_id
                LEFT JOIN categories pc ON pc.id = c.parent_id
                LEFT JOIN product_presentations pr ON pr.product_id = p.id AND pr.is_base AND pr.active
                WHERE p.id = ? AND p.tenant_id = ?""", r.productId(), t);
        if (rows.isEmpty()) throw ApiException.notFound("Producto no encontrado");
        Map<String, Object> p = rows.get(0);
        String event = r.masterId() != null ? "AUTOLLENADO" : "MANUAL";
        jdbc.update("INSERT INTO master_events (tenant_id, kind) VALUES (?, ?)", t, event);

        Map<String, Object> master = null;
        if (r.masterId() != null) {
            List<Map<String, Object>> m = jdbc.queryForList("SELECT id, barcode, code_type, display_name, brand, quantity, unit, category "
                    + "FROM master_products WHERE id = ? AND " + MasterCatalogService.VISIBLE.replace("m.", ""), r.masterId(), t);
            if (!m.isEmpty()) {
                master = m.get(0);
                jdbc.update("UPDATE master_products SET uses = uses + 1 WHERE id = ?", r.masterId());
            }
        }
        if (!settings.current().shareCatalog) return new CreatedResult(event, null);
        String barcode = (String) p.get("barcode");
        if (!MasterText.isBarcode(barcode)) return new CreatedResult(event, null);
        barcode = barcode.trim();

        String name = (String) p.get("name");
        String brand = (String) p.get("brand");
        String unit = (String) p.get("unit");
        String category = p.get("parent") != null ? p.get("parent") + ": " + p.get("cat") : (String) p.get("cat");
        if ("Varios".equalsIgnoreCase(category)) category = null;

        // ¿El código ya está en la base (activo)? Solo se compara el nombre para proponer correcciones.
        List<Map<String, Object>> same = jdbc.queryForList(
                "SELECT id, display_name, status FROM master_products WHERE barcode = ? AND status <> 'RECHAZADO'", barcode);
        String kind;
        Long masterRef = null;
        if (!same.isEmpty() && "ACTIVO".equals(same.get(0).get("status"))) {
            if (MasterText.similarity(name, (String) same.get(0).get("display_name")) >= 0.5) return new CreatedResult(event, null);
            kind = "CORRECCION";
            masterRef = ((Number) same.get(0).get("id")).longValue();
        } else if (master != null && "PENDIENTE".equals(master.get("code_type"))) {
            kind = "CODIGO_PENDIENTE";
            masterRef = ((Number) master.get("id")).longValue();
        } else if (master != null && "REAL".equals(master.get("code_type")) && "MISMO".equals(r.relation())) {
            kind = "CODIGO_ALTERNO";
            masterRef = ((Number) master.get("id")).longValue();
        } else {
            kind = "NUEVO";
        }

        Integer today = jdbc.queryForObject("SELECT count(*) FROM master_contributions WHERE tenant_id = ? AND created_at > now() - interval '1 day'",
                Integer.class, t);
        if (today != null && today >= DAILY_LIMIT) return new CreatedResult(event, null);

        int inserted = jdbc.update("""
                INSERT INTO master_contributions (tenant_id, product_id, barcode, kind, master_id, name, name_search, brand, unit, category)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING""",
                t, r.productId(), barcode, kind, masterRef, cut(name, 200), cut(MasterText.fold(name), 400), cut(brand, 100), unit,
                cut(category, 80));
        if (inserted == 0) return new CreatedResult(event, null);
        if (!"CORRECCION".equals(kind)) evaluate(barcode, kind, masterRef, t, master);
        return new CreatedResult(event, kind);
    }

    /** Revisa si los aportes de un código ya alcanzan para entrar al catálogo de todos. */
    void evaluate(String barcode, String kind, Long masterRef, Long contributor, Map<String, Object> master) {
        if ("CODIGO_PENDIENTE".equals(kind)) {
            double pts = points("SELECT tenant_id FROM master_contributions WHERE barcode = ? AND kind = 'CODIGO_PENDIENTE' "
                    + "AND master_id = ? AND status = 'PENDIENTE'", barcode, masterRef);
            if (pts >= PENDING_POINTS && !barcodeTaken(barcode)) {
                jdbc.update("UPDATE master_products SET barcode = ?, code_type = 'REAL', updated_at = now() WHERE id = ? AND code_type = 'PENDIENTE'",
                        barcode, masterRef);
                jdbc.update("UPDATE master_contributions SET status = 'APLICADO' WHERE barcode = ? AND kind = 'CODIGO_PENDIENTE' AND master_id = ?",
                        barcode, masterRef);
            }
            return;
        }
        // NUEVO o CODIGO_ALTERNO: una fila EN_REVISION por código, visible solo para quien aportó primero.
        List<Map<String, Object>> row = jdbc.queryForList("SELECT id, status FROM master_products WHERE barcode = ? AND status <> 'RECHAZADO'", barcode);
        Long id;
        if (row.isEmpty()) {
            Map<String, Object> c = jdbc.queryForMap("SELECT name, brand, unit, category FROM master_contributions "
                    + "WHERE barcode = ? AND tenant_id = ? AND kind = ?", barcode, contributor, kind);
            boolean alt = "CODIGO_ALTERNO".equals(kind) && master != null;
            String display = alt ? (String) master.get("display_name") : (String) c.get("name");
            id = jdbc.queryForObject("""
                    INSERT INTO master_products (barcode, code_type, name, display_name, name_search, brand, quantity, unit, category,
                                                 source, status, owner_tenant_id, confirmations)
                    VALUES (?, 'REAL', ?, ?, ?, ?, ?, ?, ?, 'TIENDAS', 'EN_REVISION', ?, 0) RETURNING id""", Long.class,
                    barcode, display, display, MasterText.fold(display), alt ? master.get("brand") : c.get("brand"),
                    alt ? master.get("quantity") : null, alt ? master.get("unit") : c.get("unit"),
                    alt ? master.get("category") : c.get("category"), contributor);
        } else {
            id = ((Number) row.get(0).get("id")).longValue();
            if ("ACTIVO".equals(row.get(0).get("status"))) return;
        }
        // Agrupa por nombre parecido al nombre más completo; suma puntos de tiendas distintas.
        List<Map<String, Object>> all = jdbc.queryForList("""
                SELECT mc.tenant_id, mc.name, mc.brand, mc.unit, mc.category, mc.kind
                FROM master_contributions mc WHERE mc.barcode = ? AND mc.kind IN ('NUEVO', 'CODIGO_ALTERNO') AND mc.status = 'PENDIENTE'""", barcode);
        String best = all.stream().map(m -> (String) m.get("name")).max(Comparator.comparingInt(n -> MasterText.tokens(n).size())).orElse(null);
        if (best == null) return;
        Map<Long, Boolean> tenants = new LinkedHashMap<>();
        for (Map<String, Object> m : all) {
            if ("CODIGO_ALTERNO".equals(m.get("kind")) || MasterText.similarity(best, (String) m.get("name")) >= SIMILAR) {
                tenants.put(((Number) m.get("tenant_id")).longValue(), true);
            }
        }
        double pts = weigh(tenants.keySet());
        jdbc.update("UPDATE master_products SET confirmations = ?, updated_at = now() WHERE id = ?", tenants.size(), id);
        if (pts >= APPROVE_POINTS) {
            boolean altRow = all.stream().anyMatch(m -> "CODIGO_ALTERNO".equals(m.get("kind")));
            if (altRow) {
                jdbc.update("UPDATE master_products SET status = 'ACTIVO', owner_tenant_id = NULL, updated_at = now() WHERE id = ?", id);
            } else {
                jdbc.update("UPDATE master_products SET status = 'ACTIVO', owner_tenant_id = NULL, name = ?, display_name = ?, name_search = ?, "
                        + "updated_at = now() WHERE id = ?", best, best, MasterText.fold(best), id);
            }
            jdbc.update("UPDATE master_contributions SET status = 'APLICADO', master_id = ? WHERE barcode = ? AND kind IN ('NUEVO', 'CODIGO_ALTERNO') "
                    + "AND status = 'PENDIENTE'", id, barcode);
        }
    }

    private boolean barcodeTaken(String barcode) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM master_products WHERE barcode = ? AND status <> 'RECHAZADO'", Integer.class, barcode);
        return n != null && n > 0;
    }

    private double points(String sql, Object... args) {
        Set<Long> ids = new LinkedHashSet<>(jdbc.queryForList(sql, Long.class, args));
        return weigh(ids);
    }

    /** Tienda con suscripción pagada = 1 punto; en prueba o sin pago = 0,5 (así no basta con abrir tiendas de prueba). */
    double weigh(Collection<Long> tenantIds) {
        if (tenantIds.isEmpty()) return 0;
        String in = String.join(",", Collections.nCopies(tenantIds.size(), "?"));
        // Pagada o de cortesía (tiendas anteriores a los planes, sin prueba ni pago) = 1; en prueba o vencida = 0,5.
        List<Boolean> paid = jdbc.queryForList("SELECT ((paid_until IS NOT NULL AND paid_until > now()) OR (paid_until IS NULL AND trial_ends_at IS NULL)) "
                        + "FROM tenants WHERE id IN (" + in + ")",
                Boolean.class, tenantIds.toArray());
        return paid.stream().mapToDouble(b -> Boolean.TRUE.equals(b) ? 1.0 : 0.5).sum();
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }
}
