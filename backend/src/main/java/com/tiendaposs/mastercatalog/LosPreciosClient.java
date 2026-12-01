package com.tiendaposs.mastercatalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * API de datos abiertos de Los Precios (https://losprecios.co/información/api). Licencia: los datos de la API se pueden usar
 * "para cualquier objetivo, de lucro o no" (las imágenes NO; no se descargan). Necesita una clave gratuita que da el autor
 * ({@code LOSPRECIOS_API_KEY}); sin clave todo responde vacío. Máximo una consulta por segundo: se respeta aquí mismo.
 * Aparte para poder simularlo en las pruebas.
 */
@Component
public class LosPreciosClient {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(LosPreciosClient.class);
    private static final String BASE = "https://losprecios.co/";

    private final ObjectMapper json;
    private final String key;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    private long lastCall = 0;

    public LosPreciosClient(ObjectMapper json, @Value("${app.master-catalog.losprecios-key:}") String key) {
        this.json = json;
        this.key = key == null ? "" : key.trim();
    }

    public boolean configured() {
        return !key.isEmpty();
    }

    /** Un ítem por código EAN-13 (los EAN-8 se convierten como pide la API: 9999 + código + dígito de control). */
    public Optional<JsonNode> item(String barcode, Integer municipio) {
        String ean = barcode.length() == 8 ? MasterText.withCheckDigit("9999" + barcode) : barcode;
        Map<String, String> p = new LinkedHashMap<>();
        p.put("CódigoEAN13", ean);
        if (municipio != null) p.put("MunicipioID", municipio.toString());
        return call("ítem/detalles", p);
    }

    /** Búsqueda de ítems por nombre. */
    public Optional<JsonNode> search(String term, Integer municipio) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("Término", term);
        p.put("Tipo", "Ítem");
        if (municipio != null) p.put("MunicipioID", municipio.toString());
        return call("buscar/resultado", p);
    }

    /** Tiendas (D1, Ara, Carulla…) de un municipio, o todas. */
    public Optional<JsonNode> stores(Integer municipio) {
        Map<String, String> p = new LinkedHashMap<>();
        if (municipio != null) p.put("MunicipioID", municipio.toString());
        return call("tienda/lista", p);
    }

    /** Una página del catálogo de una tienda. */
    public Optional<JsonNode> store(long storeId, Integer municipio, int page) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("ID", String.valueOf(storeId));
        if (municipio != null) p.put("MunicipioID", municipio.toString());
        p.put("Página", String.valueOf(page));
        return call("tienda/detalles", p);
    }

    /** Devuelve "Datos" si Resultado = Ok; vacío si no hay clave, no existe o el servicio falla. */
    synchronized Optional<JsonNode> call(String path, Map<String, String> params) {
        if (!configured()) return Optional.empty();
        try {
            long wait = 1100 - (System.currentTimeMillis() - lastCall);       // máx. una consulta por segundo
            if (wait > 0) Thread.sleep(wait);
            StringBuilder url = new StringBuilder(BASE).append(enc(path).replace("%2F", "/")).append("?ClaveAPI=").append(enc(key));
            for (Map.Entry<String, String> e : params.entrySet()) url.append('&').append(enc(e.getKey())).append('=').append(enc(e.getValue()));
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(url.toString())).timeout(Duration.ofSeconds(8))
                    .header("User-Agent", "EcomerxioPOS-Catalog/1.0").GET().build(), HttpResponse.BodyHandlers.ofString());
            lastCall = System.currentTimeMillis();
            if (r.statusCode() != 200) return Optional.empty();
            JsonNode root = json.readTree(r.body());
            if (root.path("ErrorID").asInt(0) != 0) {
                if (root.path("ErrorID").asInt() == 1 || root.path("ErrorID").asInt() == 12) log.warn("Los Precios rechazó la clave de API");
                return Optional.empty();
            }
            return Optional.of(root.path("Datos"));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (Exception e) {
            log.debug("Los Precios no respondió ({}): {}", path, e.toString());
            return Optional.empty();
        }
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
