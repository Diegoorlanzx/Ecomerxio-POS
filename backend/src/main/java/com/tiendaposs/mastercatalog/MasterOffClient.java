package com.tiendaposs.mastercatalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;

/**
 * Consulta UN producto por código en Open Food Facts / Open Beauty Facts / Open Products Facts (API v2, solo lectura).
 * Aparte para poder simularlo en las pruebas. Devuelve el nodo "product" si existe; vacío si no está o si el servicio falla.
 */
@Component
public class MasterOffClient {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(MasterOffClient.class);
    static final String FIELDS = "product_name_es,product_name,generic_name_es,brands,quantity,categories_tags,image_front_url,image_front_small_url";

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
}
