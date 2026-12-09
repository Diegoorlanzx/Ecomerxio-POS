package com.tiendaposs.catalog;

import com.tiendaposs.audit.AuditService;
import com.tiendaposs.catalog.CatalogRepos.*;
import com.tiendaposs.common.ApiException;
import com.tiendaposs.tenant.TenantContext;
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

    public InternalBarcodeService(PresentationRepository presentations, ProductRepository products, AuditService audit) {
        this.presentations = presentations;
        this.products = products;
        this.audit = audit;
    }

    public record NextCode(String code) {}

    public record AssignRequest(List<Long> productIds) {}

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

    /** Da código interno a la presentación base de cada producto que no tenga ninguno. */
    @Transactional
    public AssignResult assign(AssignRequest r) {
        Long t = TenantContext.require();
        if (r == null || r.productIds() == null || r.productIds().isEmpty()) throw ApiException.badRequest("Elige al menos un producto");
        if (r.productIds().size() > 1000) throw ApiException.badRequest("Máximo 1.000 productos a la vez");
        List<Assigned> out = new ArrayList<>();
        int skipped = 0;
        long seq = 0;
        for (Long id : new LinkedHashSet<>(r.productIds())) {
            Product p = products.findByIdAndTenantId(id, t).orElse(null);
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
            String code = nextFrom(t, seq);
            seq = Long.parseLong(code.substring(3, 12)) + 1;
            base.barcode = code;
            presentations.saveAndFlush(base);
            out.add(new Assigned(p.id, p.name, code));
        }
        if (!out.isEmpty()) {
            audit.log("CODIGOS_INTERNOS", "PRODUCT", null, "Generó " + out.size() + " códigos de barras internos");
        }
        return new AssignResult(out.size(), skipped, out);
    }
}
