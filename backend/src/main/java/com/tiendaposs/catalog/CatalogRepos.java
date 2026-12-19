package com.tiendaposs.catalog;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public final class CatalogRepos {
    private CatalogRepos() {
    }

    public interface CategoryRepository extends JpaRepository<Category, Long> {
        List<Category> findByTenantIdOrderBySortOrderAscNameAsc(Long tenantId);

        Optional<Category> findByIdAndTenantId(Long id, Long tenantId);

        @Query("select c from Category c where c.tenantId = ?1 and lower(c.name) = lower(?2) and ((?3 is null and c.parentId is null) or c.parentId = ?3)")
        Optional<Category> findByName(Long tenantId, String name, Long parentId);

        @Query("select count(c) from Category c where c.parentId = ?1")
        long countChildren(Long id);
    }

    /** {@code lockById} (de {@link ProductLocking}) bloquea la fila y relee la existencia: ver ProductLockingImpl. */
    public interface ProductRepository extends JpaRepository<Product, Long>, ProductLocking {
        Optional<Product> findByIdAndTenantId(Long id, Long tenantId);

        @Query("select p from Product p where p.tenantId = ?1 and lower(p.sku) = lower(?2)")
        Optional<Product> findBySku(Long tenantId, String sku);

        @Query("select count(p) > 0 from Product p where p.tenantId = ?1 and lower(p.sku) = lower(?2) and (?3 is null or p.id <> ?3)")
        boolean skuTaken(Long tenantId, String sku, Long excludeId);

        @Query("""
                select p from Product p where p.tenantId = :tenantId
                  and (:allCategories = true or p.categoryId in :categoryIds)
                  and (:status is null or p.status = :status)
                  and (:review is null or p.catalogReview = :review)
                  and (:pre is null or concat(' ', cast(function('translate', lower(p.name), 'áéíóúüñ-/', 'aeiouun  ') as String)) like :word or concat(' ', cast(function('translate', lower(coalesce(p.brand, '')), 'áéíóúüñ-/', 'aeiouun  ') as String)) like :word
                       or lower(p.sku) like :pre
                       or (:mid is not null and (cast(function('translate', lower(p.name), 'áéíóúüñ-/', 'aeiouun  ') as String) like :mid or cast(function('translate', lower(coalesce(p.brand, '')), 'áéíóúüñ-/', 'aeiouun  ') as String) like :mid or lower(p.sku) like :mid))
                       or exists (select 1 from Presentation pr where pr.productId = p.id and pr.barcode = :code)
                       or exists (select 1 from Product c where c.parentId = p.id and (lower(c.sku) like :pre
                           or concat(' ', cast(function('translate', lower(coalesce(c.variantLabel, '')), 'áéíóúüñ-/', 'aeiouun  ') as String)) like :word
                           or exists (select 1 from Presentation cp where cp.productId = c.id and cp.barcode = :code))))
                  and (:level is null or (:level = 'TOP' and p.parentId is null) or (:level = 'ITEMS' and p.productType <> 'PADRE')
                       or (:level = 'STOCK' and p.productType <> 'PADRE' and p.productType <> 'COMBO'))
                order by case when :pre is null then 0 when cast(function('translate', lower(p.name), 'áéíóúüñ-/', 'aeiouun  ') as String) like :pre then 0 when concat(' ', cast(function('translate', lower(p.name), 'áéíóúüñ-/', 'aeiouun  ') as String)) like :word then 1 else 2 end
                """)
        Page<Product> search(Long tenantId, boolean allCategories, Collection<Long> categoryIds, String status, String pre, String word,
                             String mid, String code, String level, String review, Pageable pageable);

        List<Product> findByParentIdOrderByIdAsc(Long parentId);

        List<Product> findByParentIdIn(Collection<Long> parentIds);

        /**
         * Capital en mercancía: existencias (las negativas cuentan 0) × costo. Fila única: valor de lo activo, valor de lo
         * descontinuado y cuántos productos descontinuados aún tienen existencias. Las variantes siguen el estado de su padre.
         */
        @Query(value = """
                select coalesce(sum(case when not disc then v end), 0), coalesce(sum(case when disc then v end), 0),
                       count(*) filter (where disc and v > 0)
                from (select greatest(p.stock, 0) * p.cost as v, (p.status <> 'ACTIVE' or coalesce(f.status, 'ACTIVE') <> 'ACTIVE') as disc
                      from products p left join products f on f.id = p.parent_id
                      where p.tenant_id = ?1 and p.product_type <> 'PADRE') x
                """, nativeQuery = true)
        List<Object[]> stockValue(Long tenantId);

        @Query("select p from Product p where p.tenantId = ?1 and p.plu = ?2")
        Optional<Product> findByPlu(Long tenantId, String plu);

        List<Product> findByTenantIdAndStatusOrderByNameAsc(Long tenantId, String status);

        /** Solo las columnas de existencia (sin la foto ni lo demás): id, trackStock, stock, reserved, stockMin, stockMax. */
        @Query("select p.id, p.trackStock, p.stock, p.reserved, p.stockMin, p.stockMax from Product p where p.tenantId = ?1 and p.status = 'ACTIVE'")
        List<Object[]> stockRows(Long tenantId);

        /**
         * Lo que usa el inventario inteligente (sin descripción, foto, variantes ni impuestos): id, name, sku, categoryId,
         * unit, stock, cost, lastCost, stockMin, stockMax, safetyStock, trackStock, createdAt. Activos, por nombre.
         */
        @Query("select p.id, p.name, p.sku, p.categoryId, p.unit, p.stock, p.cost, p.lastCost, p.stockMin, p.stockMax, p.safetyStock, "
                + "p.trackStock, p.createdAt from Product p where p.tenantId = ?1 and p.status = 'ACTIVE' order by p.name")
        List<Object[]> insightRows(Long tenantId);

        /** Productos publicados en la tienda en línea (sin contar variantes ni los que llevan serial). */
        @Query("select count(p) from Product p where p.tenantId = ?1 and p.status = 'ACTIVE' and p.onlineVisible = true "
                + "and p.parentId is null and p.trackSerials = false")
        long countOnlinePublished(Long tenantId);

        @Query(value = "select version from catalog_versions where tenant_id = ?1", nativeQuery = true)
        List<Number> catalogVersion(Long tenantId);

        List<Product> findByTenantIdOrderByNameAsc(Long tenantId);

        long countByCategoryId(Long categoryId);
    }

    public interface ComboComponentRepository extends JpaRepository<ComboComponent, Long> {
        List<ComboComponent> findByComboIdOrderBySortOrderAscIdAsc(Long comboId);

        List<ComboComponent> findByComboIdIn(Collection<Long> comboIds);

        List<ComboComponent> findByTenantId(Long tenantId);

        @Query("select count(c) > 0 from ComboComponent c where c.componentId = ?1")
        boolean usedAsComponent(Long productId);

        void deleteByComboId(Long comboId);
    }

    public interface PresentationRepository extends JpaRepository<Presentation, Long> {
        List<Presentation> findByProductIdOrderBySortOrderAscIdAsc(Long productId);

        List<Presentation> findByProductIdIn(Collection<Long> productIds);

        List<Presentation> findByTenantId(Long tenantId);

        Optional<Presentation> findByIdAndTenantId(Long id, Long tenantId);

        @Query("select p from Presentation p where p.tenantId = ?1 and p.barcode = ?2")
        Optional<Presentation> findByBarcode(Long tenantId, String barcode);

        /** Mayor código interno de la tienda (EAN-13 que empieza por el prefijo dado). */
        @Query(value = "select max(barcode) from product_presentations where tenant_id = ?1 and barcode like ?2 and length(barcode) = 13", nativeQuery = true)
        String maxBarcodeLike(Long tenantId, String pattern);
    }

    public interface PriceHistoryRepository extends JpaRepository<PriceHistory, Long> {
        List<PriceHistory> findTop100ByProductIdAndTenantIdOrderByCreatedAtDesc(Long productId, Long tenantId);
    }
}
