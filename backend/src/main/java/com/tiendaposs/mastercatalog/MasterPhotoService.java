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

    public MasterPhotoService(JdbcTemplate jdbc, ObjectMapper json, @Value("${app.master-catalog.photos-enabled:true}") boolean enabled) {
        this.jdbc = jdbc;
        this.json = json;
        this.enabled = enabled;
    }

    public record Photo(String dataUrl, String credit) {
    }

    public Optional<Photo> photo(String barcode) {
        if (!enabled || !MasterText.isBarcode(barcode)) return Optional.empty();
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
