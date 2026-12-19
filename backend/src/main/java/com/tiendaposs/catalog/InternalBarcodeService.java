package com.tiendaposs.catalog;

import com.tiendaposs.audit.AuditService;
import com.tiendaposs.catalog.CatalogRepos.*;
import com.tiendaposs.common.ApiException;
import com.tiendaposs.tenant.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Códigos de barras internos para lo que no trae código de fábrica (fruver, granos, panadería).
 * Formato EAN-13 "299" + 9 dígitos + dígito de control: el rango 2 es de uso interno de cada tienda
 * (GS1), así que nunca choca con un código de fábrica, y el catálogo maestro lo ignora. Con "299" y PLU
 * de 4 o 5 dígitos que no empiecen por 9, tampoco coincide con una etiqueta de báscula.
 */
@Service
public class InternalBarcodeService {

    static final String PREFIX = "299";

    private final PresentationRepository presentations;
    private final ProductRepository products;
    private final AuditService audit;
    private final JdbcTemplate jdbc;

    public InternalBarcodeService(PresentationRepository presentations, ProductRepository products, AuditService audit, JdbcTemplate jdbc) {
        this.presentations = presentations;
        this.products = products;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    public record NextCode(String code) {}

    /** Un producto y el código que la tienda le quiere poner; sin código = el POS genera uno interno. */
    public record Item(Long productId, String code) {}

    /** {@code productIds}: generar código a todos (forma anterior). {@code items}: código propio o generado por producto. */
    public record AssignRequest(List<Long> productIds, List<Item> items) {}

    public record CheckRequest(List<Item> items) {}

    /** Un código que no se puede usar, con el motivo. */
    public record Conflict(Long productId, String code, String message) {}

    public record CheckResult(List<Conflict> conflicts) {}

    public record CustomCodes(List<Long> productIds) {}

    public record ChangeRequest(String code) {}

    public record Assigned(Long productId, String name, String code) {}

    public record AssignResult(int assigned, int skipped, List<Assigned> codes) {}

    /** Dígito de control EAN-13 de los primeros 12 dígitos. */
    static int check(String first12) {
        int sum = 0;
        for (int i = 0; i < 12; i++) sum += (first12.charAt(i) - '0') * (i % 2 == 0 ? 1 : 3);
        return (10 - sum % 10) % 10;
    }

    static String build(long seq) {
        String first12 = PREFIX + String.format("%09d", seq);
        return first12 + check(first12);
    }

    /** Siguiente código libre de la tienda (no lo reserva: se guarda al guardar el producto). */
    @Transactional(readOnly = true)
    public NextCode next() {
        Long t = TenantContext.require();
        return new NextCode(nextFrom(t, 0));
    }

    private String nextFrom(Long tenantId, long minSeq) {
        String max = presentations.maxBarcodeLike(tenantId, PREFIX + "%");
        long seq = max == null ? 1 : Long.parseLong(max.substring(3, 12)) + 1;
        seq = Math.max(seq, minSeq);
        String code = build(seq);
        while (presentations.findByBarcode(tenantId, code).isPresent()) code = build(++seq);
        return code;
    }

    /** Productos con código propio de la tienda (los que se manejan en la Hoja de códigos). */
    @Transactional(readOnly = true)
    public CustomCodes customCodes() {
        Long t = TenantContext.require();
        return new CustomCodes(jdbc.queryForList("""
                SELECT p.id FROM products p
                WHERE p.tenant_id = ? AND (p.custom_barcode OR EXISTS (
                    SELECT 1 FROM product_presentations pp WHERE pp.product_id = p.id AND pp.is_base AND pp.barcode ~ '^299[0-9]{10}$'))""",
                Long.class, t));
    }

    private boolean isCustom(Product p, Presentation base) {
        return p.customBarcode || (base != null && base.barcode != null && base.barcode.matches("299\\d{10}"));
    }

    /** Cambia el código propio de un producto. Los de código de fábrica no se tocan aquí (se cambian en su ficha). */
    @Transactional
    public Assigned change(Long productId, ChangeRequest r) {
        Long t = TenantContext.require();
        Product p = products.findByIdAndTenantId(productId, t).orElseThrow(() -> ApiException.notFound("Producto no encontrado"));
        Presentation base = presentations.findByProductIdOrderBySortOrderAscIdAsc(p.id).stream().filter(x -> x.isBase).findFirst()
                .orElseThrow(() -> ApiException.badRequest("El producto no tiene presentación principal"));
        if (base.barcode != null && !base.barcode.isBlank() && !isCustom(p, base)) {
            throw ApiException.badRequest("Este producto tiene código de fábrica: no se cambia en la Hoja de códigos.");
        }
        String code = clean(r == null ? null : r.code());
        if (code == null) throw ApiException.field("code", "escribe el código");
        String why = codeProblem(t, p.id, code);
        if (why != null) throw ApiException.field("code", why);
        String old = base.barcode;
        base.barcode = code;
        presentations.saveAndFlush(base);
        p.customBarcode = true;
        products.save(p);
        audit.log("CODIGO_PROPIO_CAMBIADO", "PRODUCT", p.id, "Cambió el código de " + p.name + ": " + (old == null ? "sin código" : old) + " → " + code);
        return new Assigned(p.id, p.name, code);
    }

    /** Revisa los códigos que la tienda escribió, sin guardar nada (para avisar antes de guardar). */
    @Transactional(readOnly = true)
    public CheckResult check(CheckRequest r) {
        Long t = TenantContext.require();
        return new CheckResult(conflicts(t, r == null || r.items() == null ? List.of() : r.items()));
    }

    private List<Conflict> conflicts(Long t, List<Item> items) {
        List<Conflict> out = new ArrayList<>();
        Map<String, Long> seen = new HashMap<>();
        for (Item it : items) {
            String code = clean(it.code());
            if (code == null) continue;
            String why = codeProblem(t, it.productId(), code);
            Long other = seen.putIfAbsent(code.toLowerCase(), it.productId());
            if (why == null && other != null && !other.equals(it.productId())) why = "Está repetido en la lista";
            if (why != null) out.add(new Conflict(it.productId(), code, why));
        }
        return out;
    }

    /** Por qué no sirve este código para este producto; null si sirve. */
    private String codeProblem(Long t, Long productId, String code) {
        if (!code.matches("[A-Za-z0-9-]{3,30}")) return "Usa entre 3 y 30 letras o números, sin espacios";
        if (code.matches("\\d{13}") && check(code.substring(0, 12)) != code.charAt(12) - '0') {
            return "El último dígito no corresponde a un código de barras de 13 dígitos: revisa que esté bien escrito";
        }
        Optional<Presentation> used = presentations.findByBarcode(t, code);
        if (used.isPresent() && !used.get().productId.equals(productId)) return "Ya lo usa «" + nameOf(used.get().productId) + "»";
        Optional<Product> bySku = products.findBySku(t, code);
        if (bySku.isPresent() && !bySku.get().id.equals(productId)) return "Es el código (SKU) de «" + bySku.get().name + "»";
        return null;
    }

    private String nameOf(Long productId) {
        return products.findById(productId).map(p -> p.name).orElse("otro producto");
    }

    private static String clean(String code) {
        return code == null || code.isBlank() ? null : code.trim();
    }

    /**
     * Da código a la presentación base de cada producto que no tenga ninguno: el que la tienda escribió (si está libre)
     * o uno interno generado. Si algún código escrito no sirve, no se guarda nada. Nunca cambia un código que ya existe.
     */
    @Transactional
    public AssignResult assign(AssignRequest r) {
        Long t = TenantContext.require();
        List<Item> items = r == null ? List.of()
                : r.items() != null ? r.items()
                : r.productIds() == null ? List.of() : r.productIds().stream().map(id -> new Item(id, null)).toList();
        if (items.isEmpty()) throw ApiException.badRequest("Elige al menos un producto");
        if (items.size() > 1000) throw ApiException.badRequest("Máximo 1.000 productos a la vez");
        List<Conflict> bad = conflicts(t, items);
        if (!bad.isEmpty()) {
            Conflict c = bad.get(0);
            throw ApiException.badRequest((bad.size() == 1 ? "Un código no se puede usar" : bad.size() + " códigos no se pueden usar")
                    + ": " + c.code() + " — " + c.message() + ". No se guardó ningún código.");
        }
        // Primero los escritos por la tienda (así los generados nunca los toman), luego los automáticos.
        List<Item> ordered = new ArrayList<>(items.stream().filter(i -> clean(i.code()) != null).toList());
        ordered.addAll(items.stream().filter(i -> clean(i.code()) == null).toList());
        List<Assigned> out = new ArrayList<>();
        Set<Long> done = new HashSet<>();
        int skipped = 0, own = 0;
        long seq = 0;
        for (Item it : ordered) {
            Product p = it.productId() == null || !done.add(it.productId()) ? null : products.findByIdAndTenantId(it.productId(), t).orElse(null);
            if (p == null || "PADRE".equals(p.productType)) {
                skipped++;
                continue;
            }
            List<Presentation> list = presentations.findByProductIdOrderBySortOrderAscIdAsc(p.id);
            Presentation base = list.stream().filter(x -> x.isBase).findFirst().orElse(null);
            boolean hasCode = list.stream().anyMatch(x -> x.barcode != null && !x.barcode.isBlank());
            if (base == null || hasCode) {
                skipped++;
                continue;
            }
            String code = clean(it.code());
            if (code != null) {
                own++;
            } else {
                code = nextFrom(t, seq);
                seq = Long.parseLong(code.substring(3, 12)) + 1;
            }
            base.barcode = code;
            presentations.saveAndFlush(base);
            p.customBarcode = true;
            products.save(p);
            out.add(new Assigned(p.id, p.name, code));
        }
        if (!out.isEmpty()) {
            audit.log("CODIGOS_INTERNOS", "PRODUCT", null, "Puso código de barras a " + out.size() + " productos ("
                    + own + " escritos por la tienda, " + (out.size() - own) + " generados)");
        }
        return new AssignResult(out.size(), skipped, out);
    }
}
