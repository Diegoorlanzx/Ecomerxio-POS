package com.tiendaposs.mastercatalog;

import com.tiendaposs.common.ApiException;
import com.tiendaposs.tenant.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;

/**
 * La base aprende de las tiendas (PLAN_CATALOGO_MAESTRO Fase 4 y PLAN_FUENTES_CATALOGO Fases 0-2). Todas las fuentes de las
 * tiendas entran por {@link #contribute}: crear un producto (TIENDA), una factura electrónica del proveedor (FACTURA), un Excel
 * importado (IMPORTACION) y los productos que la tienda ya tenía (CATALOGO_ACTUAL).
 *
 * <p>Se guarda SOLO código, nombre, marca, unidad y categoría (nunca precio, costo, stock, proveedor ni datos de la tienda).
 * El código debe ser un GTIN válido (dígito de control). Puntos por tienda según el origen ({@code master_source_weights}):
 * una factura vale 1,5; una tienda que paga 1; en prueba 0,5. Con 3 puntos de tiendas distintas y nombres parecidos el
 * producto pasa al catálogo de todos; un código para un licor "pendiente" necesita 2.</p>
 */
@Service
public class MasterContributionService {

    static final double APPROVE_POINTS = 3.0;
    static final double PENDING_POINTS = 2.0;
    static final double SIMILAR = 0.6;
    /** Parecido mínimo para proponer un código a una fila "pendiente por escanear" sin que la tienda la haya elegido. */
    static final double PENDING_MATCH = 0.75;
    static final int DAILY_LIMIT = 200;
    static final int BATCH_LIMIT = 2000;

    public static final String TIENDA = "TIENDA", FACTURA = "FACTURA", IMPORTACION = "IMPORTACION", CATALOGO_ACTUAL = "CATALOGO_ACTUAL";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate newTx;

    public MasterContributionService(JdbcTemplate jdbc, PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.newTx = new TransactionTemplate(txManager);
        this.newTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Un producto candidato, venga de donde venga. */
    public record Candidate(Long productId, String barcode, String name, String brand, String unit, String category) {
    }

    /** {@code relation}: si eligió una sugerencia con otro código, MISMO (mismo producto, código nuevo) u OTRA (otra presentación). */
    public record CreatedRequest(Long productId, Long masterId, String relation) {
    }

    public record CreatedResult(String event, String contribution) {
    }

    // ------------------------------------------------------------------ crear producto (TIENDA)

    @Transactional
    public CreatedResult recordCreation(CreatedRequest r) {
        Long t = TenantContext.require();
        if (r.productId() == null) throw ApiException.field("productId", "falta el producto");
        Candidate c = productCandidate(t, r.productId());
        if (c == null) throw ApiException.notFound("Producto no encontrado");
        String event = r.masterId() != null ? "AUTOLLENADO" : "MANUAL";
        jdbc.update("INSERT INTO master_events (tenant_id, kind) VALUES (?, ?)", t, event);

        Map<String, Object> master = null;
        if (r.masterId() != null) {
            List<Map<String, Object>> m = jdbc.queryForList("SELECT id, barcode, code_type, display_name, brand, quantity, unit, category "
                    + "FROM master_products WHERE id = ? AND " + MasterCatalogService.VISIBLE.replace("m.", ""), r.masterId(), t);
            if (!m.isEmpty()) {
                master = m.get(0);
                // Una tienda colombiana lo creó: se vende en Colombia.
                jdbc.update("UPDATE master_products SET uses = uses + 1, in_colombia = true WHERE id = ?", r.masterId());
                // Lo llenó el catálogo: queda en "Del catálogo, por revisar" en Inventario hasta que la tienda lo revise.
                jdbc.update("UPDATE products SET catalog_review = 'PENDIENTE' WHERE id = ? AND tenant_id = ? AND catalog_review IS NULL", r.productId(), t);
            }
        }
        if (!shares(t)) return new CreatedResult(event, null);
        return new CreatedResult(event, contribute(t, c, TIENDA, master, r.relation()));
    }

    // ------------------------------------------------------------------ factura del proveedor (FACTURA)

    /** Una línea de factura electrónica: código GTIN, descripción del proveedor y el producto de la tienda con el que se emparejó. */
    public record InvoiceLine(String gtin, String description, Long productId) {
    }

    /**
     * Fase 1: al confirmar una factura del proveedor. Si la tienda emparejó la línea con un producto suyo, vale el nombre de la
     * tienda (lo pudo corregir); si no, la descripción del proveedor limpia. Nunca sale precio, IVA, proveedor ni número.
     * Corre en su propia transacción: un problema aquí nunca tumba la recepción de la mercancía.
     */
    public int recordInvoice(Long tenantId, List<InvoiceLine> lines) {
        if (lines == null || lines.isEmpty()) return 0;
        try {
            Integer n = newTx.execute(st -> {
                if (!shares(tenantId)) return 0;
                int count = 0;
                for (InvoiceLine l : lines.subList(0, Math.min(lines.size(), BATCH_LIMIT))) {
                    if (!MasterText.validGtin(l.gtin())) continue;
                    Candidate own = l.productId() == null ? null : productCandidate(tenantId, l.productId());
                    Candidate c = own != null && own.name() != null
                            ? new Candidate(own.productId(), l.gtin().trim(), own.name(), own.brand(), own.unit(), own.category())
                            : new Candidate(l.productId(), l.gtin().trim(), l.description(), null, null, null);
                    if (contribute(tenantId, c, FACTURA, null, null) != null) count++;
                }
                return count;
            });
            return n == null ? 0 : n;
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(getClass()).warn("No se pudieron aportar las líneas de la factura: {}", e.toString());
            return 0;
        }
    }

    // ------------------------------------------------------------------ catálogo de la tienda (IMPORTACION / CATALOGO_ACTUAL)

    /** Fase 2: productos de la tienda (importados de Excel o los que ya tenía). En su propia transacción; nunca falla hacia afuera. */
    public int recordProducts(Long tenantId, Collection<Long> productIds, String origin) {
        if (productIds == null || productIds.isEmpty()) return 0;
        try {
            Integer n = newTx.execute(st -> {
                if (!shares(tenantId)) return 0;
                int count = 0;
                for (Long id : productIds.stream().limit(BATCH_LIMIT).toList()) {
                    Candidate c = productCandidate(tenantId, id);
                    if (c != null && contribute(tenantId, c, origin, null, null) != null) count++;
                }
                return count;
            });
            return n == null ? 0 : n;
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(getClass()).warn("No se pudieron aportar los productos importados: {}", e.toString());
            return 0;
        }
    }

    /** ¿La tienda deja que sus productos ayuden a la base? (interruptor en Tipo de negocio y módulos). */
    boolean shares(Long tenantId) {
        List<Boolean> s = jdbc.queryForList("SELECT share_catalog FROM store_settings WHERE tenant_id = ?", Boolean.class, tenantId);
        return s.isEmpty() || !Boolean.FALSE.equals(s.get(0));
    }

    private Candidate productCandidate(Long tenantId, Long productId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT p.name, p.brand, p.unit, c.name AS cat, pc.name AS parent, pr.barcode
                FROM products p
                LEFT JOIN categories c ON c.id = p.category_id
                LEFT JOIN categories pc ON pc.id = c.parent_id
                LEFT JOIN product_presentations pr ON pr.product_id = p.id AND pr.is_base AND pr.active
                WHERE p.id = ? AND p.tenant_id = ?""", productId, tenantId);
        if (rows.isEmpty()) return null;
        Map<String, Object> p = rows.get(0);
        String category = p.get("parent") != null ? p.get("parent") + ": " + p.get("cat") : (String) p.get("cat");
        if ("Varios".equalsIgnoreCase(category)) category = null;
        return new Candidate(productId, (String) p.get("barcode"), (String) p.get("name"), (String) p.get("brand"), (String) p.get("unit"), category);
    }

    // ------------------------------------------------------------------ núcleo

    /**
     * Registra un aporte y revisa si ya alcanza para entrar a la base. Devuelve el tipo de aporte (NUEVO, CODIGO_PENDIENTE,
     * CODIGO_ALTERNO, CORRECCION) o null si no hubo aporte (código inválido, ya estaba igual, tope, repetido).
     */
    String contribute(Long t, Candidate c, String origin, Map<String, Object> master, String relation) {
        if (c == null || !MasterText.validGtin(c.barcode())) return null;
        String barcode = c.barcode().trim();
        String name = MasterText.cleanName(c.name());
        if (!MasterText.usefulName(name)) return null;

        List<Map<String, Object>> same = jdbc.queryForList(
                "SELECT id, display_name, status FROM master_products WHERE barcode = ? AND status <> 'RECHAZADO'", barcode);
        String kind;
        Long masterRef = null;
        if (!same.isEmpty() && "ACTIVO".equals(same.get(0).get("status"))) {
            // Ya está: solo se anota si la tienda lo nombra muy distinto (corrección para el panel; no se aplica sola).
            if (!TIENDA.equals(origin) || MasterText.similarity(name, (String) same.get(0).get("display_name")) >= 0.5) return null;
            kind = "CORRECCION";
            masterRef = ((Number) same.get(0).get("id")).longValue();
        } else if (master != null && "PENDIENTE".equals(master.get("code_type"))) {
            kind = "CODIGO_PENDIENTE";
            masterRef = ((Number) master.get("id")).longValue();
        } else if (master != null && "REAL".equals(master.get("code_type")) && "MISMO".equals(relation)) {
            kind = "CODIGO_ALTERNO";
            masterRef = ((Number) master.get("id")).longValue();
        } else {
            Long pending = same.isEmpty() ? pendingMatch(name) : null;
            if (pending != null) {
                kind = "CODIGO_PENDIENTE";
                masterRef = pending;
            } else {
                kind = "NUEVO";
            }
        }

        if (TIENDA.equals(origin)) {
            Integer today = jdbc.queryForObject("SELECT count(*) FROM master_contributions WHERE tenant_id = ? AND origin = 'TIENDA' "
                    + "AND created_at > now() - interval '1 day'", Integer.class, t);
            if (today != null && today >= DAILY_LIMIT) return null;
        }
        int inserted = jdbc.update("""
                INSERT INTO master_contributions (tenant_id, product_id, barcode, kind, master_id, name, name_search, brand, unit, category, origin)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING""",
                t, c.productId(), barcode, kind, masterRef, cut(name, 200), cut(MasterText.fold(name), 400), cut(c.brand(), 100), c.unit(),
                cut(c.category(), 80), origin);
        if (inserted == 0) return null;
        if (!"CORRECCION".equals(kind)) evaluate(barcode, kind, masterRef, t, master);
        return kind;
    }

    /** Fila "pendiente por escanear" (licores) con nombre muy parecido y ÚNICA: se le propone el código. */
    private Long pendingMatch(String name) {
        List<String> toks = MasterText.tokens(name);
        if (toks.size() < 2) return null;
        // Prefiltro por la palabra más larga para no comparar contra toda la base.
        String key = toks.stream().max(Comparator.comparingInt(String::length)).orElse("");
        List<Map<String, Object>> cands = jdbc.queryForList("SELECT id, display_name FROM master_products WHERE code_type = 'PENDIENTE' "
                + "AND status = 'ACTIVO' AND name_search LIKE ?", "%" + MasterText.like(key) + "%");
        return MasterText.bestPending(name, cands, PENDING_MATCH);
    }

    /** Revisa si los aportes de un código ya alcanzan para entrar al catálogo de todos. */
    void evaluate(String barcode, String kind, Long masterRef, Long contributor, Map<String, Object> master) {
        if ("CODIGO_PENDIENTE".equals(kind)) {
            double pts = points(jdbc.queryForList("SELECT tenant_id, origin FROM master_contributions WHERE barcode = ? AND kind = 'CODIGO_PENDIENTE' "
                    + "AND master_id = ? AND status = 'PENDIENTE'", barcode, masterRef));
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
            Map<String, Object> c = jdbc.queryForList("SELECT name, brand, unit, category, origin FROM master_contributions "
                    + "WHERE barcode = ? AND tenant_id = ? AND kind = ? ORDER BY id LIMIT 1", barcode, contributor, kind).get(0);
            boolean alt = "CODIGO_ALTERNO".equals(kind) && master != null;
            String display = alt ? (String) master.get("display_name")
                    : MasterCategorizer.displayName((String) c.get("name"), (String) c.get("brand"), null);
            String unit = alt ? (String) master.get("unit") : (String) c.get("unit");
            if (unit == null || !Set.of("UNIDAD", "KILOGRAMO", "GRAMO", "LITRO", "MILILITRO", "METRO", "LIBRA").contains(unit)) unit = "UNIDAD";
            String category = alt ? (String) master.get("category") : (String) c.get("category");
            if (category == null) category = MasterCategorizer.categorize("OFF", display, List.of());
            id = jdbc.queryForObject("""
                    INSERT INTO master_products (barcode, code_type, name, display_name, name_search, brand, quantity, unit, category,
                                                 source, status, owner_tenant_id, confirmations, origin)
                    VALUES (?, 'REAL', ?, ?, ?, ?, ?, ?, ?, 'TIENDAS', 'EN_REVISION', ?, 0, ?) RETURNING id""", Long.class,
                    barcode, display, display, MasterText.fold(display), alt ? master.get("brand") : c.get("brand"),
                    alt ? master.get("quantity") : null, unit, category, contributor, c.get("origin"));
        } else {
            id = ((Number) row.get(0).get("id")).longValue();
            if ("ACTIVO".equals(row.get(0).get("status"))) return;
        }
        // Agrupa por nombre parecido al nombre más completo; suma puntos de tiendas distintas (cada una con su mejor origen).
        List<Map<String, Object>> all = jdbc.queryForList("""
                SELECT mc.tenant_id, mc.name, mc.kind, mc.origin
                FROM master_contributions mc WHERE mc.barcode = ? AND mc.kind IN ('NUEVO', 'CODIGO_ALTERNO') AND mc.status = 'PENDIENTE'""", barcode);
        String best = all.stream().map(m -> (String) m.get("name")).max(Comparator.comparingInt(n -> MasterText.tokens(n).size())).orElse(null);
        if (best == null) return;
        List<Map<String, Object>> agree = all.stream()
                .filter(m -> "CODIGO_ALTERNO".equals(m.get("kind")) || MasterText.similarity(best, (String) m.get("name")) >= SIMILAR).toList();
        long stores = agree.stream().map(m -> ((Number) m.get("tenant_id")).longValue()).distinct().count();
        double pts = points(agree);
        jdbc.update("UPDATE master_products SET confirmations = ?, updated_at = now() WHERE id = ?", (int) stores, id);
        if (pts >= APPROVE_POINTS) {
            boolean altRow = all.stream().anyMatch(m -> "CODIGO_ALTERNO".equals(m.get("kind")));
            if (altRow) {
                jdbc.update("UPDATE master_products SET status = 'ACTIVO', owner_tenant_id = NULL, updated_at = now() WHERE id = ?", id);
            } else {
                String display = MasterCategorizer.displayName(best, null, null);
                jdbc.update("UPDATE master_products SET status = 'ACTIVO', owner_tenant_id = NULL, name = ?, display_name = ?, name_search = ?, "
                        + "updated_at = now() WHERE id = ?", best, display, MasterText.fold(display), id);
            }
            jdbc.update("UPDATE master_contributions SET status = 'APLICADO', master_id = ? WHERE barcode = ? AND kind IN ('NUEVO', 'CODIGO_ALTERNO') "
                    + "AND status = 'PENDIENTE'", id, barcode);
        }
    }

    private boolean barcodeTaken(String barcode) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM master_products WHERE barcode = ? AND status <> 'RECHAZADO'", Integer.class, barcode);
        return n != null && n > 0;
    }

    /**
     * Puntos de un grupo de aportes: cada tienda cuenta UNA vez, con el peso de su mejor origen. El peso depende de si la tienda
     * paga (o es de cortesía) o está en prueba ({@code master_source_weights}).
     */
    double points(List<Map<String, Object>> contributions) {
        if (contributions.isEmpty()) return 0;
        Map<String, double[]> weights = new HashMap<>();
        jdbc.query("SELECT origin, paid_weight, trial_weight FROM master_source_weights", rs -> {
            weights.put(rs.getString(1), new double[]{rs.getBigDecimal(2).doubleValue(), rs.getBigDecimal(3).doubleValue()});
        });
        Set<Long> ids = new HashSet<>();
        for (Map<String, Object> m : contributions) ids.add(((Number) m.get("tenant_id")).longValue());
        String in = String.join(",", Collections.nCopies(ids.size(), "?"));
        Map<Long, Boolean> paid = new HashMap<>();
        jdbc.query("SELECT id, ((paid_until IS NOT NULL AND paid_until > now()) OR (paid_until IS NULL AND trial_ends_at IS NULL)) "
                + "FROM tenants WHERE id IN (" + in + ")", rs -> {
            paid.put(rs.getLong(1), rs.getBoolean(2));
        }, ids.toArray());
        Map<Long, Double> perStore = new HashMap<>();
        for (Map<String, Object> m : contributions) {
            long tid = ((Number) m.get("tenant_id")).longValue();
            double[] w = weights.getOrDefault((String) m.get("origin"), new double[]{1.0, 0.5});
            double v = Boolean.TRUE.equals(paid.get(tid)) ? w[0] : w[1];
            perStore.merge(tid, v, Math::max);
        }
        return perStore.values().stream().mapToDouble(Double::doubleValue).sum();
    }

    /** Para pruebas y el panel: puntos actuales de un código nuevo. */
    double pointsFor(String barcode) {
        return points(jdbc.queryForList("SELECT tenant_id, origin FROM master_contributions WHERE barcode = ? AND kind = 'NUEVO' AND status = 'PENDIENTE'",
                barcode));
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }
}
