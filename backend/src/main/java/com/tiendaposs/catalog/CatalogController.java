package com.tiendaposs.catalog;

import com.tiendaposs.catalog.CatalogDtos.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api")
public class CatalogController {

    private final CatalogService catalog;
    private final ProductCsvService csv;
    private final ProductBulkService bulk;
    private final AdvancedCatalogService advanced;
    private final InternalBarcodeService internalCodes;
    private final CategoryBulkService categoryBulk;

    public CatalogController(CatalogService catalog, ProductCsvService csv, ProductBulkService bulk, AdvancedCatalogService advanced,
                             InternalBarcodeService internalCodes, CategoryBulkService categoryBulk) {
        this.catalog = catalog;
        this.categoryBulk = categoryBulk;
        this.internalCodes = internalCodes;
        this.advanced = advanced;
        this.csv = csv;
        this.bulk = bulk;
    }

    @GetMapping("/categories")
    @PreAuthorize("hasAnyAuthority('PRODUCTOS_VER','POS_VENDER','INVENTARIO_VER')")
    public List<CategoryDto> categories() {
        return catalog.listCategories();
    }

    @PostMapping("/categories")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PRODUCTOS_EDITAR')")
    public CategoryDto createCategory(@Valid @RequestBody CategoryRequest r) {
        return catalog.saveCategory(null, r);
    }

    @PutMapping("/categories/{id}")
    @PreAuthorize("hasAuthority('PRODUCTOS_EDITAR')")
    public CategoryDto updateCategory(@PathVariable Long id, @Valid @RequestBody CategoryRequest r) {
        return catalog.saveCategory(id, r);
    }

    @PostMapping("/categories/bulk")
    @PreAuthorize("hasAuthority('PRODUCTOS_EDITAR')")
    public CategoryBulkService.Result bulkCategories(@Valid @RequestBody CategoryBulkService.Request r) {
        return categoryBulk.apply(r);
    }

    @DeleteMapping("/categories/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('PRODUCTOS_EDITAR')")
    public void deleteCategory(@PathVariable Long id) {
        catalog.deleteCategory(id);
    }

    @GetMapping("/products")
    @PreAuthorize("hasAnyAuthority('PRODUCTOS_VER','INVENTARIO_VER')")
    public PageDto<ProductDto> products(@RequestParam(required = false) String q,
                                        @RequestParam(required = false) Long categoryId,
                                        @RequestParam(required = false) String status,
                                        @RequestParam(required = false) String stock,
                                        @RequestParam(required = false) String sort,
                                        @RequestParam(required = false) String level,
                                        @RequestParam(required = false) String review,
                                        @RequestParam(defaultValue = "0") int page,
                                        @RequestParam(defaultValue = "50") int size) {
        return catalog.search(q, categoryId, status, stock, level, review, Math.max(page, 0), Math.min(Math.max(size, 1), 100), sort);
    }

    @GetMapping("/products/stock-value")
    @PreAuthorize("hasAnyAuthority('PRODUCTOS_VER','INVENTARIO_VER')")
    public StockValueDto stockValue() {
        return catalog.stockValue();
    }

    @GetMapping("/products/{id}")
    @PreAuthorize("hasAnyAuthority('PRODUCTOS_VER','INVENTARIO_VER','POS_VENDER')")
    public ProductDto product(@PathVariable Long id) {
        return catalog.get(id);
    }

    @GetMapping("/products/barcode/{code}")
    @PreAuthorize("hasAnyAuthority('PRODUCTOS_VER','INVENTARIO_VER','POS_VENDER')")
    public ProductDto byBarcode(@PathVariable String code) {
        return catalog.byBarcode(code);
    }

    /** Siguiente código de barras interno libre (para productos sin código de fábrica). */
    @GetMapping("/products/internal-barcode/next")
    @PreAuthorize("hasAuthority('PRODUCTOS_EDITAR')")
    public InternalBarcodeService.NextCode nextInternalBarcode() {
        return internalCodes.next();
    }

    /** Da código interno a los productos elegidos que no tengan ninguno. */
    @PostMapping("/products/internal-barcodes")
    @PreAuthorize("hasAuthority('PRODUCTOS_EDITAR')")
    public InternalBarcodeService.AssignResult assignInternalBarcodes(@RequestBody InternalBarcodeService.AssignRequest r) {
        return internalCodes.assign(r);
    }

    /** Productos con código propio de la tienda (los que maneja la Hoja de códigos). */
    @GetMapping("/products/custom-codes")
    @PreAuthorize("hasAnyAuthority('PRODUCTOS_VER','INVENTARIO_VER')")
    public InternalBarcodeService.CustomCodes customCodes() {
        return internalCodes.customCodes();
    }

    /** Cambia el código propio de un producto (nunca uno de fábrica). */
    @PutMapping("/products/{id}/custom-code")
    @PreAuthorize("hasAuthority('PRODUCTOS_EDITAR')")
    public InternalBarcodeService.Assigned changeCustomCode(@PathVariable Long id, @RequestBody InternalBarcodeService.ChangeRequest r) {
        return internalCodes.change(id, r);
    }

    /** Revisa los códigos que la tienda escribió (en uso, repetidos, mal escritos) sin guardar nada. */
    @PostMapping("/products/internal-barcodes/check")
    @PreAuthorize("hasAuthority('PRODUCTOS_EDITAR')")
    public InternalBarcodeService.CheckResult checkInternalBarcodes(@RequestBody InternalBarcodeService.CheckRequest r) {
        return internalCodes.check(r);
    }

    @PostMapping("/products")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PRODUCTOS_EDITAR')")
    public ProductDto create(@Valid @RequestBody ProductRequest r) {
        return catalog.create(r);
    }

    @PutMapping("/products/{id}")
    @PreAuthorize("hasAuthority('PRODUCTOS_EDITAR')")
    public ProductDto update(@PathVariable Long id, @Valid @RequestBody ProductRequest r) {
        return catalog.updateByUser(id, r);
    }

    @PostMapping("/products/{id}/status")
    @PreAuthorize("hasAuthority('PRODUCTOS_EDITAR')")
    public ProductDto status(@PathVariable Long id, @Valid @RequestBody StatusRequest r) {
        return catalog.setStatus(id, r.status());
    }

    @GetMapping("/products/{id}/price-history")
    @PreAuthorize("hasAnyAuthority('PRODUCTOS_VER','INVENTARIO_VER')")
    public List<PriceHistoryDto> priceHistory(@PathVariable Long id) {
        return catalog.priceHistory(id);
    }

    @PostMapping("/products/bulk")
    @PreAuthorize("hasAnyAuthority('PRODUCTOS_EDITAR','PRODUCTOS_PRECIOS')")
    public ProductBulkService.BulkResult bulk(@Valid @RequestBody BulkRequest r) {
        return bulk.apply(r);
    }

    @GetMapping("/products/export")
    @PreAuthorize("hasAuthority('PRODUCTOS_IMPORTAR')")
    public ResponseEntity<byte[]> export(@RequestParam(defaultValue = "xlsx") String format) {
        if ("csv".equalsIgnoreCase(format)) {
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"productos-" + LocalDate.now() + ".csv\"")
                    .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                    .body(csv.export().getBytes(StandardCharsets.UTF_8));
        }
        return xlsx("productos-" + LocalDate.now() + ".xlsx", csv.exportXlsx());
    }

    /** Plantilla en Excel (.xlsx): se abre como tabla, con listas desplegables y una hoja de instrucciones. */
    @GetMapping("/products/import-template")
    @PreAuthorize("hasAuthority('PRODUCTOS_IMPORTAR')")
    public ResponseEntity<byte[]> template() {
        return xlsx("plantilla-productos.xlsx", csv.templateXlsx());
    }

    private static ResponseEntity<byte[]> xlsx(String name, byte[] body) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(body);
    }

    /** {@code csv}: texto del CSV; {@code xlsx}: el archivo de Excel en base64. */
    public record ImportRequest(String csv, String xlsx) {
    }

    @PostMapping("/products/import")
    @PreAuthorize("hasAuthority('PRODUCTOS_IMPORTAR')")
    public ImportResult importCsv(@RequestBody ImportRequest r) {
        if (r.xlsx() != null && !r.xlsx().isBlank()) {
            if (r.xlsx().length() > 7_000_000) {
                throw com.tiendaposs.common.ApiException.badRequest("El archivo es demasiado grande (máx. 5 MB)");
            }
            byte[] bytes;
            try {
                bytes = java.util.Base64.getDecoder().decode(r.xlsx().trim());
            } catch (IllegalArgumentException e) {
                throw com.tiendaposs.common.ApiException.badRequest("No se pudo leer el archivo de Excel");
            }
            return csv.importXlsx(bytes);
        }
        if (r.csv() == null || r.csv().length() > 5_000_000) {
            throw com.tiendaposs.common.ApiException.badRequest("El archivo está vacío o es demasiado grande (máx. 5 MB)");
        }
        return csv.importCsv(r.csv());
    }

    @GetMapping("/pos/catalog")
    @PreAuthorize("hasAnyAuthority('POS_VENDER','PRODUCTOS_VER')")
    public List<PosProduct> posCatalog() {
        return catalog.posCatalog();
    }

    @GetMapping("/pos/catalog/version")
    @PreAuthorize("hasAnyAuthority('POS_VENDER','PRODUCTOS_VER')")
    public CatalogVersion posCatalogVersion() {
        return catalog.posCatalogVersion();
    }

    @GetMapping("/pos/stock")
    @PreAuthorize("hasAnyAuthority('POS_VENDER','PRODUCTOS_VER')")
    public List<PosStock> posStock() {
        return catalog.posStock();
    }

    @PutMapping("/products/{id}/variants")
    @PreAuthorize("hasAuthority('PRODUCTOS_EDITAR')")
    public ProductDto variants(@PathVariable Long id, @Valid @RequestBody VariantsRequest r) {
        return advanced.saveVariants(id, r);
    }

    @PutMapping("/products/{id}/components")
    @PreAuthorize("hasAuthority('PRODUCTOS_EDITAR')")
    public ProductDto components(@PathVariable Long id, @Valid @RequestBody ComponentsRequest r) {
        return advanced.saveComponents(id, r);
    }

    @DeleteMapping("/products/{id}/components")
    @PreAuthorize("hasAuthority('PRODUCTOS_EDITAR')")
    public ProductDto removeComponents(@PathVariable Long id) {
        return advanced.removeComponents(id);
    }

    @GetMapping("/products/scale/{code}")
    @PreAuthorize("hasAnyAuthority('POS_VENDER','PRODUCTOS_VER')")
    public ScaleCodeDto scale(@PathVariable String code) {
        return advanced.parseScale(code);
    }
}
