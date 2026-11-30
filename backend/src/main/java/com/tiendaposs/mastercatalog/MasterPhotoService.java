package com.tiendaposs.mastercatalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Fase 6: foto sugerida del producto. Pregunta a Open Food Facts (o Beauty/Products Facts) la foto del frente, la baja
 * (máx. 400 KB, solo de sus servidores de imágenes) y la devuelve como data URL para que la tienda la use si quiere.
 * La URL queda guardada en master_products.photo_url. Licencia de las fotos: CC BY-SA (se muestra el crédito en la app).
 * Se apaga con {@code app.master-catalog.photos-enabled=false} (pruebas, o si el servicio externo falla).
 */
@Service
public class MasterPhotoService {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(MasterPhotoService.class);
    private static final Set<String> IMAGE_HOSTS = Set.of("images.openfoodfacts.org", "images.openbeautyfacts.org",
            "images.openproductsfacts.org", "static.openfoodfacts.org");
    private static final int MAX_BYTES = 400_000;

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final boolean enabled;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    private final String storagePublicBase;

    public MasterPhotoService(JdbcTemplate jdbc, ObjectMapper json, @Value("${app.master-catalog.photos-enabled:true}") boolean enabled,
                              @Value("${app.storage.public-base-url:}") String storagePublicBase) {
        this.storagePublicBase = storagePublicBase == null ? "" : storagePublicBase;
        this.jdbc = jdbc;
        this.json = json;
        this.enabled = enabled;
    }

    public record Photo(String dataUrl, String credit) {
    }

    public record ShareResult(boolean shared, String reason) {
    }

    /**
     * Fase 6 de PLAN_FUENTES_CATALOGO: la tienda acepta compartir la foto de su producto con la base, para un código que la
     * base tiene SIN foto. Se reduce a 400 px (JPEG) y se guarda sin datos de la tienda (tenant_id solo para el tope diario).
     */
    @org.springframework.transaction.annotation.Transactional
    public ShareResult share(Long tenantId, Long productId) {
        List<Map<String, Object>> p = jdbc.queryForList("SELECT p.photo, pr.barcode FROM products p "
                + "LEFT JOIN product_presentations pr ON pr.product_id = p.id AND pr.is_base AND pr.active "
                + "WHERE p.id = ? AND p.tenant_id = ?", productId, tenantId);
        if (p.isEmpty()) return new ShareResult(false, "el producto no existe");
        String photo = (String) p.get(0).get("photo");
        String barcode = (String) p.get(0).get("barcode");
        if (photo == null || photo.isBlank()) return new ShareResult(false, "el producto no tiene foto");
        if (!MasterText.validGtin(barcode)) return new ShareResult(false, "el producto no tiene un código de barras válido");
        List<String> cur = jdbc.queryForList("SELECT coalesce(photo_url, '') FROM master_products WHERE barcode = ? AND status = 'ACTIVO'",
                String.class, barcode);
        if (cur.isEmpty()) return new ShareResult(false, "el código no está en la base");
        if (!cur.get(0).isEmpty() && !"-".equals(cur.get(0))) return new ShareResult(false, "la base ya tiene foto de este producto");
        Integer has = jdbc.queryForObject("SELECT count(*) FROM master_photos WHERE barcode = ? AND status = 'ACTIVO'", Integer.class, barcode);
        if (has != null && has > 0) return new ShareResult(false, "la base ya tiene foto de este producto");
        Integer today = jdbc.queryForObject("SELECT count(*) FROM master_photos WHERE tenant_id = ? AND created_at > now() - interval '1 day'",
                Integer.class, tenantId);
        if (today != null && today >= 50) return new ShareResult(false, "tope diario de fotos compartidas");
        String data = shrink(photo);
        if (data == null) return new ShareResult(false, "no se pudo leer la foto");
        jdbc.update("INSERT INTO master_photos (barcode, tenant_id, data) VALUES (?, ?, ?) ON CONFLICT DO NOTHING", barcode, tenantId, data);
        return new ShareResult(true, null);
    }

    /** Foto (data URL o enlace del almacenamiento propio) → JPEG de máx. 400 px como data URL. */
    String shrink(String photo) {
        try {
            byte[] bytes;
            if (photo.startsWith("data:image/")) {
                bytes = Base64.getDecoder().decode(photo.substring(photo.indexOf(',') + 1));
            } else if (photo.startsWith("https://") && !storagePublicBase.isBlank() && photo.startsWith(storagePublicBase)) {
                HttpResponse<byte[]> r = http.send(HttpRequest.newBuilder(URI.create(photo)).timeout(Duration.ofSeconds(8)).GET().build(),
                        HttpResponse.BodyHandlers.ofByteArray());
                if (r.statusCode() != 200 || r.body().length > 3_000_000) return null;
                bytes = r.body();
            } else {
                return null;
            }
            java.awt.image.BufferedImage img = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(bytes));
            if (img == null) return null;
            double k = Math.min(1.0, 400.0 / Math.max(img.getWidth(), img.getHeight()));
            int w = Math.max(1, (int) Math.round(img.getWidth() * k)), h = Math.max(1, (int) Math.round(img.getHeight() * k));
            java.awt.image.BufferedImage out = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB);
            java.awt.Graphics2D g = out.createGraphics();
            g.setColor(java.awt.Color.WHITE);
            g.fillRect(0, 0, w, h);
            g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(img, 0, 0, w, h, null);
            g.dispose();
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(out, "jpg", bo);
            return "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(bo.toByteArray());
        } catch (Exception e) {
            return null;
        }
    }

    public Optional<Photo> photo(String barcode) {
        if (!MasterText.isBarcode(barcode)) return Optional.empty();
        // Fase 6: foto que compartió una tienda (no depende de Open Food Facts).
        List<String> shared = jdbc.queryForList("SELECT data FROM master_photos WHERE barcode = ? AND status = 'ACTIVO'", String.class, barcode);
        if (!shared.isEmpty()) return Optional.of(new Photo(shared.get(0), "Foto compartida por una tienda de Ecomerxio (CC BY-SA)"));
        if (!enabled) return Optional.empty();
        List<String[]> rows = jdbc.query("SELECT source, photo_url FROM master_products WHERE barcode = ? AND status = 'ACTIVO'",
                (rs, i) -> new String[]{rs.getString(1), rs.getString(2)}, barcode);
        if (rows.isEmpty()) return Optional.empty();
        String source = rows.get(0)[0];
        String url = rows.get(0)[1];
        try {
            if (url == null || url.isBlank()) {
                String api = switch (source) {
                    case "OBF" -> "https://world.openbeautyfacts.org";
                    case "OPF" -> "https://world.openproductsfacts.org";
                    default -> "https://world.openfoodfacts.org";
                };
                HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(api + "/api/v2/product/" + barcode
                                + ".json?fields=image_front_small_url,image_front_url"))
                        .timeout(Duration.ofSeconds(5)).header("User-Agent", "EcomerxioPOS-Catalog/1.0").GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                if (r.statusCode() != 200) return Optional.empty();
                JsonNode p = json.readTree(r.body()).path("product");
                url = p.path("image_front_url").asText(p.path("image_front_small_url").asText(""));
                if (url.isBlank()) {
                    jdbc.update("UPDATE master_products SET photo_url = '-' WHERE barcode = ?", barcode);
                    return Optional.empty();
                }
                jdbc.update("UPDATE master_products SET photo_url = ? WHERE barcode = ?", url, barcode);
            }
            if ("-".equals(url)) return Optional.empty();
            URI u = URI.create(url);
            if (!"https".equals(u.getScheme()) || !IMAGE_HOSTS.contains(u.getHost())) return Optional.empty();
            HttpResponse<byte[]> img = http.send(HttpRequest.newBuilder(u).timeout(Duration.ofSeconds(6))
                    .header("User-Agent", "EcomerxioPOS-Catalog/1.0").GET().build(), HttpResponse.BodyHandlers.ofByteArray());
            String type = img.headers().firstValue("content-type").orElse("");
            if (img.statusCode() != 200 || !type.startsWith("image/") || img.body().length > MAX_BYTES) return Optional.empty();
            return Optional.of(new Photo("data:" + type.split(";")[0] + ";base64," + Base64.getEncoder().encodeToString(img.body()),
                    "Foto: Open Food Facts (CC BY-SA)"));
        } catch (Exception e) {
            log.debug("Sin foto para {}: {}", barcode, e.toString());
            return Optional.empty();
        }
    }
}
