package com.tiendaposs.catalog;

import com.tiendaposs.audit.AuditService;
import com.tiendaposs.catalog.CatalogRepos.CategoryRepository;
import com.tiendaposs.tenant.TenantContext;
import com.tiendaposs.common.ApiException;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Cambios sobre varias categorías a la vez (las que dejó el catálogo maestro suelen venir con subcategorías que la
 * tienda no quiere):
 * <ul>
 *   <li>PRINCIPAL: las subcategorías elegidas pasan a ser categorías principales. Si ya hay una principal con ese
 *       nombre, sus productos se pasan a esa y la subcategoría se borra.</li>
 *   <li>UNIR: los productos de las elegidas (y de sus subcategorías) pasan a {@code targetId}; las elegidas se borran.</li>
 *   <li>ELIMINAR: borra las elegidas que no tienen productos ni subcategorías.</li>
 * </ul>
 */
@Service
public class CategoryBulkService {

    public record Request(@NotNull @Size(min = 1, max = 500, message = "elige entre 1 y 500 categorías") List<Long> categoryIds,
                          @NotBlank @Pattern(regexp = "PRINCIPAL|UNIR|ELIMINAR", message = "acción no válida") String action,
                          Long targetId) {
    }

    /** {@code changed}: categorías tocadas; {@code moved}: productos que cambiaron de categoría. */
    public record Result(int changed, int moved, List<String> skipped) {
    }

    private final CategoryRepository categories;
    private final JdbcTemplate jdbc;
    private final AuditService audit;

    public CategoryBulkService(CategoryRepository categories, JdbcTemplate jdbc, AuditService audit) {
        this.categories = categories;
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @Transactional
    public Result apply(Request r) {
        Long t = TenantContext.require();
        Map<Long, Category> all = categories.findByTenantIdOrderBySortOrderAscNameAsc(t).stream()
                .collect(Collectors.toMap(c -> c.id, Function.identity()));
        Set<Long> ids = new LinkedHashSet<>(r.categoryIds());
        for (Long id : ids) if (!all.containsKey(id)) throw ApiException.field("categoryIds", "una de las categorías no existe");
        Result res = switch (r.action()) {
            case "PRINCIPAL" -> toTopLevel(t, ids, all);
            case "UNIR" -> merge(t, ids, all, r.targetId());
            default -> deleteEmpty(ids, all);
        };
        String what = switch (r.action()) {
            case "PRINCIPAL" -> "pasó a principales";
            case "UNIR" -> "unió en «" + all.get(r.targetId()).name + "»";
            default -> "eliminó";
        };
        audit.log("CATEGORIAS_MASIVO", "CATEGORY", null, "Cambio masivo de categorías: " + what + " " + res.changed()
                + (res.changed() == 1 ? " categoría" : " categorías") + (res.moved() > 0 ? " (" + res.moved() + " productos movidos)" : ""));
        return res;
    }

    private Result toTopLevel(Long t, Set<Long> ids, Map<Long, Category> all) {
        int changed = 0, moved = 0;
        List<String> skipped = new ArrayList<>();
        for (Long id : ids) {
            Category c = all.get(id);
            if (c.parentId == null) {
                skipped.add(c.name + ": ya es una categoría principal");
                continue;
            }
            Category same = all.values().stream()
                    .filter(o -> o.parentId == null && !o.id.equals(c.id) && fold(o.name).equals(fold(c.name)))
                    .findFirst().orElse(null);
            if (same != null) {
                // Ya existe una principal con ese nombre: se juntan en ella.
                moved += moveProducts(t, c.id, same.id);
                categories.delete(c);
                all.remove(c.id);
            } else {
                c.parentId = null;
                categories.save(c);
            }
            changed++;
        }
        return new Result(changed, moved, skipped);
    }

    private Result merge(Long t, Set<Long> ids, Map<Long, Category> all, Long targetId) {
        if (targetId == null || !all.containsKey(targetId)) throw ApiException.field("targetId", "elige a cuál categoría unirlas");
        Category target = all.get(targetId);
        int changed = 0, moved = 0;
        List<String> skipped = new ArrayList<>();
        for (Long id : ids) {
            Category c = all.get(id);
            if (c == null) continue; // ya se borró como subcategoría de otra elegida
            if (c.id.equals(targetId) || Objects.equals(target.parentId, c.id)) {
                skipped.add(c.name + (c.id.equals(targetId) ? ": es la categoría de destino" : ": contiene la categoría de destino"));
                continue;
            }
            for (Category child : List.copyOf(all.values())) {
                if (!Objects.equals(child.parentId, c.id)) continue;
                moved += moveProducts(t, child.id, targetId);
                categories.delete(child);
                all.remove(child.id);
            }
            moved += moveProducts(t, c.id, targetId);
            categories.delete(c);
            all.remove(c.id);
            changed++;
        }
        return new Result(changed, moved, skipped);
    }

    private Result deleteEmpty(Set<Long> ids, Map<Long, Category> all) {
        int changed = 0;
        List<String> skipped = new ArrayList<>();
        for (Long id : ids) {
            Category c = all.get(id);
            long products = jdbc.queryForObject("SELECT count(*) FROM products WHERE category_id = ?", Long.class, c.id);
            boolean children = all.values().stream().anyMatch(o -> Objects.equals(o.parentId, c.id));
            if (products > 0 || children) {
                skipped.add(c.name + (products > 0 ? ": tiene " + products + (products == 1 ? " producto" : " productos") : ": tiene subcategorías"));
                continue;
            }
            categories.delete(c);
            all.remove(c.id);
            changed++;
        }
        return new Result(changed, 0, skipped);
    }

    private int moveProducts(Long t, Long from, Long to) {
        return jdbc.update("UPDATE products SET category_id = ?, updated_at = now() WHERE tenant_id = ? AND category_id = ?", to, t, from);
    }

    private static String fold(String s) {
        return Normalizer.normalize(s == null ? "" : s.trim().toLowerCase(), Normalizer.Form.NFD).replaceAll("\\p{M}", "");
    }
}
