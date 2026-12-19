package com.tiendaposs.mastercatalog;

import com.tiendaposs.audit.AuditService;
import com.tiendaposs.catalog.CatalogDtos.PresentationRequest;
import com.tiendaposs.catalog.CatalogDtos.ProductDto;
import com.tiendaposs.catalog.CatalogDtos.ProductRequest;
import com.tiendaposs.catalog.CatalogService;
import com.tiendaposs.common.ApiException;
import com.tiendaposs.settings.SettingsService;
import com.tiendaposs.tenant.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.*;

/**
 * Fase 3: paquetes iniciales. Lo que no trae código de barras (frutas, verduras, carnes, sueltos) y los licores se
 * agregan de un clic. Los productos sin precio quedan INACTIVOS (descontinuados) para que nunca se vendan en $0.
 */
@Service
public class MasterPacksService {

    /** Paquetes: código, nombre, descripción y el filtro SQL sobre master_products (alias m). */
    record Pack(String code, String name, String description, String where) {
    }

    static final List<Pack> PACKS = List.of(
            new Pack("FRUTAS", "Frutas", "Por libra o por unidad, con código corto para la caja o la báscula",
                    "m.code_type = 'INTERNO' AND m.category = 'Fruver: Frutas'"),
            new Pack("VERDURAS", "Verduras", "Papa, tomate, cebolla, plátano, hierbas por atado…",
                    "m.code_type = 'INTERNO' AND m.category = 'Fruver: Verduras'"),
            new Pack("CARNES", "Carnes", "Res, cerdo, pollo, pescado y embutidos por libra",
                    "m.code_type = 'INTERNO' AND m.category LIKE 'Carnes: %'"),
            new Pack("SUELTOS", "Sueltos y a granel", "Huevo por unidad, pan, granos a granel, queso campesino, hielo, bolsas…",
                    "m.code_type = 'INTERNO' AND m.internal_code >= '3001' AND m.category <> 'Cigarrillos sueltos'"),
            new Pack("CIGARRILLOS", "Cigarrillos sueltos", "Por unidad",
                    "m.code_type = 'INTERNO' AND m.category = 'Cigarrillos sueltos'"),
            new Pack("LICORES", "Licores y cervezas", "Cervezas, aguardientes, rones, whisky y vinos en sus presentaciones comunes. "
                    + "El código se guarda la primera vez que escanees la botella",
                    "m.code_type IN ('PENDIENTE', 'REAL') AND m.source = 'MANUAL' AND m.category LIKE 'Licores: %'"));

    /** Qué paquetes se sugieren marcados según el tipo de negocio. */
    static Set<String> suggested(String businessType) {
        return switch (businessType == null ? "" : businessType) {
            case "FRUVER_CARNICERIA" -> Set.of("FRUTAS", "VERDURAS", "CARNES");
            case "RESTAURANTE" -> Set.of("VERDURAS", "CARNES");
            case "TIENDA", "MIXTO" -> Set.of("FRUTAS", "VERDURAS", "SUELTOS", "LICORES", "CIGARRILLOS");
            case "DISTRIBUIDORA" -> Set.of("LICORES");
            default -> Set.of();
        };
    }

    private final JdbcTemplate jdbc;
    private final MasterCatalogService master;
    private final CatalogService catalog;
    private final SettingsService settings;
    private final AuditService audit;

    public MasterPacksService(JdbcTemplate jdbc, MasterCatalogService master, CatalogService catalog, SettingsService settings,
                              AuditService audit) {
        this.jdbc = jdbc;
        this.master = master;
        this.catalog = catalog;
        this.settings = settings;
        this.audit = audit;
    }

    public record PackItem(Long masterId, String code, String name, String unit, String category, boolean inStore) {
    }

    public record PackDto(String code, String name, String description, boolean suggested, List<PackItem> items) {
    }

    public List<PackDto> packs() {
        Long t = TenantContext.require();
        Set<String> sug = suggested(settings.current().businessType);
        // Lo que la tienda ya tiene (por nombre o por código interno como SKU): no se vuelve a ofrecer marcado.
        Set<String> names = new HashSet<>(jdbc.queryForList(
                "SELECT translate(lower(name), 'áéíóúüñ', 'aeiouun') FROM products WHERE tenant_id = ?", String.class, t));
        Set<String> skus = new HashSet<>(jdbc.queryForList("SELECT sku FROM products WHERE tenant_id = ? AND sku IS NOT NULL", String.class, t));
        List<PackDto> out = new ArrayList<>();
        for (Pack p : PACKS) {
            List<PackItem> items = jdbc.query("SELECT m.id, coalesce(m.internal_code, m.barcode), m.display_name, m.unit, m.category "
                    + "FROM master_products m WHERE m.status = 'ACTIVO' AND " + p.where() + " ORDER BY m.category, m.internal_code, m.display_name",
                    (rs, i) -> new PackItem(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                            names.contains(MasterText.fold(rs.getString(3))) || (rs.getString(2) != null && skus.contains(rs.getString(2)))));
            if (!items.isEmpty()) out.add(new PackDto(p.code(), p.name(), p.description(), sug.contains(p.code()), items));
        }
        return out;
    }

    /** {@code price} vacío o 0 = se crea inactivo para ponerle precio después. */
    public record ApplyItem(Long masterId, BigDecimal price) {
    }

    public record ApplyRequest(List<ApplyItem> items) {
    }

    public record ApplyResult(int created, int inactive, int skipped, List<String> errors) {
    }

    public ApplyResult apply(ApplyRequest r) {
        Long t = TenantContext.require();
        if (r.items() == null || r.items().isEmpty()) throw ApiException.badRequest("Elige al menos un producto");
        if (r.items().size() > 400) throw ApiException.badRequest("Máximo 400 productos por vez");
        Set<String> names = new HashSet<>(jdbc.queryForList(
                "SELECT translate(lower(name), 'áéíóúüñ', 'aeiouun') FROM products WHERE tenant_id = ?", String.class, t));
        Map<String, Long> catCache = new HashMap<>();
        int created = 0, inactive = 0, skipped = 0;
        List<String> errors = new ArrayList<>();
        for (ApplyItem it : r.items()) {
            List<MasterCatalogService.MasterItem> found = jdbc.query("SELECT " + MasterCatalogService.COLS
                    + " FROM master_products m WHERE m.id = ? AND m.status = 'ACTIVO'", MasterCatalogService.ROW, it.masterId());
            if (found.isEmpty()) {
                skipped++;
                continue;
            }
            MasterCatalogService.MasterItem m = found.get(0);
            if (names.contains(MasterText.fold(m.displayName()))) {
                skipped++;
                continue;
            }
            try {
                Long categoryId = m.category() == null ? null
                        : catCache.computeIfAbsent(m.category(), c -> master.resolveCategory(c).id());
                BigDecimal price = it.price() == null || it.price().signum() < 0 ? BigDecimal.ZERO : it.price();
                ProductDto dto = create(m, categoryId, price, true);
                if (dto == null) dto = create(m, categoryId, price, false); // el código corto ya lo usa otro producto
                catalog.markFromCatalog(dto.id());
                jdbc.update("UPDATE master_products SET uses = uses + 1 WHERE id = ?", m.id());
                if (price.signum() == 0) {
                    catalog.setStatus(dto.id(), "DISCONTINUED");
                    inactive++;
                }
                names.add(MasterText.fold(m.displayName()));
                created++;
            } catch (ApiException e) {
                errors.add(m.displayName() + ": " + e.getMessage());
            }
        }
        audit.log("PAQUETES_INICIALES", "PRODUCT", null, "Agregó " + created + " productos comunes del catálogo (" + inactive + " sin precio, inactivos)");
        return new ApplyResult(created, inactive, skipped, errors);
    }

    /** Con {@code withCode}: SKU y código de báscula (PLU) = código interno. Devuelve null si ese código ya está ocupado. */
    private ProductDto create(MasterCatalogService.MasterItem m, Long categoryId, BigDecimal price, boolean withCode) {
        String code = withCode ? m.internalCode() : null;
        String unit = Set.of("UNIDAD", "KILOGRAMO", "GRAMO", "LITRO", "MILILITRO", "METRO", "LIBRA").contains(m.unit()) ? m.unit() : "UNIDAD";
        var pres = List.of(new PresentationRequest(null, "Unidad", BigDecimal.ONE, m.barcode(), price, BigDecimal.ZERO, true, true));
        var req = new ProductRequest(code, cut(m.displayName(), 160), null, cut(m.brand(), 80), null, categoryId, unit, true,
                null, null, null, null, null, null, null, null, null, pres, "Paquete inicial", null, null, null, code, null);
        try {
            return catalog.create(req);
        } catch (ApiException e) {
            if (withCode && code != null && e.getDetails() != null && (e.getDetails().containsKey("sku") || e.getDetails().containsKey("plu"))) {
                return null;
            }
            throw e;
        }
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }
}
