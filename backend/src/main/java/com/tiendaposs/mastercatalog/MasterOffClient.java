package com.tiendaposs.mastercatalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

/**
 * Consulta UN producto por código en Open Food Facts / Open Beauty Facts / Open Products Facts (API v2, solo lectura).
 * Aparte para poder simularlo en las pruebas. Devuelve el nodo "product" si existe; vacío si no está o si el servicio falla.
 */
@Component
public class MasterOffClient {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(MasterOffClient.class);
    static final String FIELDS = "product_name_es,product_name,generic_name_es,brands,quantity,categories_tags,image_front_url,image_front_small_url,countries_tags";

    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    public MasterOffClient(ObjectMapper json) {
        this.json = json;
    }

    /** {@code host}: world.openfoodfacts.org, world.openbeautyfacts.org o world.openproductsfacts.org. */
    public Optional<JsonNode> product(String host, String barcode) {
        try {
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create("https://" + host + "/api/v2/product/" + barcode + ".json?fields=" + FIELDS))
                            .timeout(Duration.ofSeconds(5)).header("User-Agent", "EcomerxioPOS-Catalog/1.0").GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() != 200) return Optional.empty();
            JsonNode root = json.readTree(r.body());
            if (root.path("status").asInt(0) != 1) return Optional.empty();
            return Optional.of(root.path("product"));
        } catch (Exception e) {
            log.debug("Open Food Facts ({}) no respondió para {}: {}", host, barcode, e.toString());
            return Optional.empty();
        }
    }

    static final String SEARCH_FIELDS = "code,product_name,product_name_es,brands,quantity,categories,countries,last_modified_t";

    /**
     * Búsqueda (search.openfoodfacts.org, sintaxis Lucene: {@code arroz diana AND countries:"en:colombia"}). Devuelve el JSON
     * completo ({hits, count, page_count}) o vacío. {@code sort}: p. ej. "-last_modified_t" (null = por relevancia).
     */
    public Optional<JsonNode> search(String query, int page, int size, String sort) {
        try {
            StringBuilder url = new StringBuilder("https://search.openfoodfacts.org/search?q=")
                    .append(java.net.URLEncoder.encode(query, java.nio.charset.StandardCharsets.UTF_8))
                    .append("&page=").append(page).append("&page_size=").append(size).append("&fields=").append(SEARCH_FIELDS);
            if (sort != null) url.append("&sort_by=").append(sort);
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(url.toString())).timeout(Duration.ofSeconds(8))
                    .header("User-Agent", "EcomerxioPOS-Catalog/1.0").GET().build(), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() != 200) return Optional.empty();
            return Optional.of(json.readTree(r.body()));
        } catch (Exception e) {
            log.debug("Búsqueda en Open Food Facts falló ({}): {}", query, e.toString());
            return Optional.empty();
        }
    }

    /**
     * Fase 5: crea o completa un producto en Open Food Facts con la cuenta gratuita de Ecomerxio (API de escritura v2,
     * formulario). Devuelve null si salió bien o el mensaje de error.
     */
    public String write(String user, String password, Map<String, String> fields) {
        try {
            StringBuilder body = new StringBuilder();
            Map<String, String> all = new java.util.LinkedHashMap<>(fields);
            all.put("user_id", user);
            all.put("password", password);
            for (Map.Entry<String, String> e : all.entrySet()) {
                if (e.getValue() == null) continue;
                if (body.length() > 0) body.append('&');
                body.append(java.net.URLEncoder.encode(e.getKey(), java.nio.charset.StandardCharsets.UTF_8)).append('=')
                        .append(java.net.URLEncoder.encode(e.getValue(), java.nio.charset.StandardCharsets.UTF_8));
            }
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create("https://world.openfoodfacts.org/cgi/product_jqm2.pl"))
                    .timeout(Duration.ofSeconds(15)).header("User-Agent", "EcomerxioPOS-Catalog/1.0")
                    .header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(body.toString())).build(),
                    HttpResponse.BodyHandlers.ofString());
            JsonNode j = json.readTree(r.body());
            return r.statusCode() == 200 && j.path("status").asInt(0) == 1 ? null : ("HTTP " + r.statusCode() + " " + j.path("status_verbose").asText(""));
        } catch (Exception e) {
            return e.toString();
        }
    }

    /** Fase 5-6: sube la foto del frente de un producto a Open Food Facts. Devuelve null si salió bien o el error. */
    public String uploadFront(String user, String password, String barcode, byte[] image, String contentType) {
        try {
            String boundary = "----ecx" + System.nanoTime();
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            java.util.function.BiConsumer<String, String> field = (k, v) -> out.writeBytes(("--" + boundary + "\r\nContent-Disposition: form-data; name=\""
                    + k + "\"\r\n\r\n" + v + "\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            field.accept("code", barcode);
            field.accept("user_id", user);
            field.accept("password", password);
            field.accept("imagefield", "front_es");
            out.writeBytes(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"imgupload_front_es\"; filename=\"front.jpg\"\r\nContent-Type: "
                    + contentType + "\r\n\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            out.writeBytes(image);
            out.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create("https://world.openfoodfacts.org/cgi/product_image_upload.pl"))
                    .timeout(Duration.ofSeconds(30)).header("User-Agent", "EcomerxioPOS-Catalog/1.0")
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary).POST(HttpRequest.BodyPublishers.ofByteArray(out.toByteArray())).build(),
                    HttpResponse.BodyHandlers.ofString());
            return r.statusCode() == 200 && r.body().contains("\"status\":\"status ok\"") ? null : ("HTTP " + r.statusCode());
        } catch (Exception e) {
            return e.toString();
        }
    }
}
