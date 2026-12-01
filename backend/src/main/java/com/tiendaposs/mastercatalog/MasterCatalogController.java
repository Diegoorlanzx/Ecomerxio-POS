package com.tiendaposs.mastercatalog;

import com.tiendaposs.common.ApiException;
import com.tiendaposs.mastercatalog.MasterCatalogService.MasterItem;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Catálogo maestro para las tiendas: autollenar al crear productos, paquetes iniciales y copia sin internet. */
@RestController
@RequestMapping("/api/master-catalog")
public class MasterCatalogController {

    private final MasterCatalogService master;
    private final MasterContributionService contributions;
    private final MasterPacksService packs;
    private final MasterPhotoService photos;
    private final MasterOffLookupService off;
    private final MasterOffSearchService offSearch;
    private final LosPreciosService losPrecios;

    public MasterCatalogController(MasterCatalogService master, MasterContributionService contributions, MasterPacksService packs,
                                   MasterPhotoService photos, MasterOffLookupService off, MasterOffSearchService offSearch,
                                   LosPreciosService losPrecios) {
        this.losPrecios = losPrecios;
        this.off = off;
        this.offSearch = offSearch;
        this.master = master;
        this.contributions = contributions;
        this.packs = packs;
        this.photos = photos;
    }

    /**
     * Busca un código (de barras o interno). Si no está en la base, pregunta en vivo a Open Food Facts y, si aparece, lo
     * guarda en la base para todos. 404 = no está en ningún lado: queda anotado como "faltante" para la curaduría.
     */
    @GetMapping("/code/{code}")
    @PreAuthorize("hasAuthority('PRODUCTOS_EDITAR')")
    public MasterItem byCode(@PathVariable String code) {
        Optional<MasterItem> found = master.byCode(code, false);
        boolean scan = MasterText.isBarcode(code);
        if (found.isPresent()) {
            if (scan) master.recordScan("found_base");
        } else if (off.lookupAndSave(code.trim()) || losPrecios.lookupAndSave(code.trim())) {
            found = master.byCode(code, false);
            if (scan && found.isPresent()) master.recordScan("found_off");
        }
        if (found.isEmpty()) master.recordMiss(code);
        return found.orElseThrow(() -> ApiException.notFound("No está en el catálogo"));
    }

    /** Sugerencias para el campo Nombre (máx. 8). */
    @GetMapping("/search")
    @PreAuthorize("hasAuthority('PRODUCTOS_EDITAR')")
    public List<MasterItem> search(@RequestParam String q, @RequestParam(defaultValue = "8") int limit) {
        if (q.length() > 80) throw ApiException.badRequest("Búsqueda muy larga");
        List<MasterItem> items = master.search(q, limit);
        // Pocas sugerencias en la base: se completa con Open Food Facts (primero lo vendido en Colombia).
        if (items.size() < 3 && q.trim().length() >= 3) {
            List<MasterItem> more = new java.util.ArrayList<>(items);
            more.addAll(offSearch.search(q, Math.min(limit, 8) - items.size()));
            return more;
        }
        return items;
    }

    public record CategoryPath(String path) {
    }

    /** Busca o crea en la tienda la categoría del catálogo ("Licores: Cervezas" → Licores › Cervezas). */
    @PostMapping("/category")
    @PreAuthorize("hasAuthority('PRODUCTOS_EDITAR')")
    public MasterCatalogService.CategoryRef category(@RequestBody CategoryPath r) {
        return master.resolveCategory(r.path());
    }

    /** La app avisa que creó un producto (autollenado o a mano). Alimenta la base (sin precios) y las métricas. */
    @PostMapping("/created")
    @PreAuthorize("hasAuthority('PRODUCTOS_EDITAR')")
    public MasterContributionService.CreatedResult created(@RequestBody MasterContributionService.CreatedRequest r) {
        return contributions.recordCreation(r);
    }

    public record ShareRequest(Long productId) {
    }

    /** Fase 6: la tienda acepta compartir la foto de su producto con la base (solo si la base no tiene foto de ese código). */
    @PostMapping("/photo-share")
    @PreAuthorize("hasAuthority('PRODUCTOS_EDITAR')")
    public MasterPhotoService.ShareResult sharePhoto(@RequestBody ShareRequest r) {
        if (r.productId() == null) throw ApiException.field("productId", "falta el producto");
        return photos.share(com.tiendaposs.tenant.TenantContext.require(), r.productId());
    }

    @GetMapping("/photo/{barcode}")
    @PreAuthorize("hasAuthority('PRODUCTOS_EDITAR')")
    public MasterPhotoService.Photo photo(@PathVariable String barcode) {
        return photos.photo(barcode).orElseThrow(() -> ApiException.notFound("Sin foto"));
    }

    @GetMapping("/packs")
    @PreAuthorize("hasAuthority('PRODUCTOS_EDITAR')")
    public List<MasterPacksService.PackDto> packs() {
        return packs.packs();
    }

    @PostMapping("/packs/apply")
    @PreAuthorize("hasAuthority('PRODUCTOS_EDITAR')")
    public MasterPacksService.ApplyResult applyPacks(@RequestBody MasterPacksService.ApplyRequest r) {
        return packs.apply(r);
    }

    /** Copia para buscar sin internet (Fase 8). */
    @GetMapping("/snapshot")
    @PreAuthorize("hasAuthority('PRODUCTOS_EDITAR')")
    public Map<String, Object> snapshot() {
        return master.snapshot();
    }

    @GetMapping("/attribution")
    public Map<String, String> attribution() {
        return Map.of("text", MasterCatalogService.ATTRIBUTION, "license", "ODbL 1.0", "url", "https://world.openfoodfacts.org");
    }
}
