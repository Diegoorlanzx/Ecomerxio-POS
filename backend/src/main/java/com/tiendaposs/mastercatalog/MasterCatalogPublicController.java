package com.tiendaposs.mastercatalog;

import com.tiendaposs.auth.RateLimiter;
import com.tiendaposs.common.ApiException;
import com.tiendaposs.mastercatalog.MasterCatalogService.MasterItem;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * Fase 7: API del catálogo para otras apps (tienda en línea de Ecomerxio, terceros). Se usa con la cabecera X-Api-Key
 * (llaves creadas en el Super Admin, con tope diario). Solo productos ACTIVOS y sin datos de ninguna tienda.
 * Licencia: la base combinada (Open Food Facts + aportes) es ODbL; cada respuesta lleva el crédito.
 */
@RestController
@RequestMapping("/api/public/catalog/v1")
public class MasterCatalogPublicController {

    private final MasterCatalogAdminService admin;
    private final MasterCatalogService master;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final RateLimiter limiter;
    private final MasterOffLookupService off;
    private final LosPreciosService losPrecios;

    public MasterCatalogPublicController(MasterCatalogAdminService admin, MasterCatalogService master,
                                         org.springframework.jdbc.core.JdbcTemplate jdbc, RateLimiter limiter, MasterOffLookupService off,
                                         LosPreciosService losPrecios) {
        this.losPrecios = losPrecios;
        this.off = off;
        this.admin = admin;
        this.master = master;
        this.jdbc = jdbc;
        this.limiter = limiter;
    }

    public record PublicItem(String barcode, String internalCode, String name, String brand, String quantity, String unit, String category) {
        static PublicItem of(MasterItem m) {
            return new PublicItem(m.barcode(), m.internalCode(), m.displayName(), m.brand(), m.quantity(), m.unit(), m.category());
        }
    }

    private void auth(String key) {
        long[] k = admin.checkApiKey(key).orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "Llave de API inválida (cabecera X-Api-Key)"));
        if (!limiter.tryAcquire("catalog-api-day", String.valueOf(k[0]), (int) k[1], 86_400)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Llegaste al tope diario de consultas de esta llave");
        }
    }

    private static Map<String, Object> wrap(Object data) {
        return Map.of("data", data, "attribution", MasterCatalogService.ATTRIBUTION, "license", "ODbL 1.0");
    }

    @GetMapping("/barcode/{code}")
    public Map<String, Object> barcode(@RequestHeader(value = "X-Api-Key", required = false) String key, @PathVariable String code) {
        auth(key);
        if (!MasterText.isBarcode(code)) throw ApiException.badRequest("Código de barras no válido");
        String sql = "SELECT " + MasterCatalogService.COLS + " FROM master_products m WHERE m.barcode = ? AND m.status = 'ACTIVO'";
        List<MasterItem> r = jdbc.query(sql, MasterCatalogService.ROW, code.trim());
        // Si no está, se pregunta en vivo a Open Food Facts (y queda guardado para todos).
        if (r.isEmpty() && (off.lookupAndSave(code.trim()) || losPrecios.lookupAndSave(code.trim()))) r = jdbc.query(sql, MasterCatalogService.ROW, code.trim());
        if (r.isEmpty()) throw ApiException.notFound("No está en el catálogo");
        return wrap(PublicItem.of(r.get(0)));
    }

    @GetMapping("/search")
    public Map<String, Object> search(@RequestHeader(value = "X-Api-Key", required = false) String key, @RequestParam String q,
                                      @RequestParam(defaultValue = "10") int limit) {
        auth(key);
        if (q.length() > 80) throw ApiException.badRequest("Búsqueda muy larga");
        return wrap(master.searchFor(null, q, Math.min(limit, 20), false).stream().map(PublicItem::of).toList());
    }
}
