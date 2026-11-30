package com.tiendaposs.mastercatalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.tiendaposs.support.AbstractIntegrationTest;
import com.tiendaposs.support.Api;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Más fuentes para el catálogo maestro (docs/PLAN_FUENTES_CATALOGO.md): validación, facturas, importaciones, catálogos, listas, fotos, cobertura. */
@TestPropertySource(properties = "app.platform.admin-key=llave-fuentes-123")
class MasterSourcesIT extends AbstractIntegrationTest {

    private static final String KEY = "llave-fuentes-123";

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    MasterContributionService contributions;
    @Autowired
    MasterJobsService jobs;

    Api api;

    @BeforeEach
    void setUp() {
        api = new Api(mvc, json);
    }

    private static String code() {
        return MasterText.withCheckDigit("7709" + String.format("%08d", ThreadLocalRandom.current().nextLong(10_000_000L, 99_999_999L)));
    }

    private void paid(Store s) {
        jdbc.update("UPDATE tenants SET paid_until = now() + interval '30 days' WHERE id = ?", s.tenantId());
    }

    private long product(String token, String name, String barcode, String photo) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("name", name, "unit", "UNIDAD",
                "presentations", List.of(Map.of("name", "Unidad", "factor", 1, "barcode", barcode, "price", 1000, "isBase", true))));
        if (photo != null) body.put("photo", photo);
        return api.post("/api/products", token, body).expect(201).json().get("id").asLong();
    }

    private JsonNode platform(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req, Object body) throws Exception {
        req.header("X-Platform-Key", KEY);
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        return body(mvc.perform(req).andExpect(status().isOk()));
    }

    @Test
    void validaElDigitoDeControlYLimpiaNombres() {
        assertThat(MasterText.validGtin("7702367001029")).isTrue();
        assertThat(MasterText.validGtin("7702367001028")).isFalse();     // dígito de control malo
        assertThat(MasterText.validGtin("2995550001112")).isFalse();     // circulación restringida (inventado por la tienda)
        assertThat(MasterText.validGtin("0000000000000")).isFalse();
        assertThat(MasterText.validGtin("049000028911")).isTrue();       // UPC-A
        assertThat(MasterText.validGtin("123")).isFalse();
        assertThat(MasterText.cleanName("ATUN LOMITOS AGUA 160GR REF 12345 COD. AB-77")).isEqualTo("ATUN LOMITOS AGUA 160GR");
        assertThat(MasterText.usefulName("12345")).isFalse();
    }

    @Test
    void facturasDelProveedorPasanConDosTiendasYNoGuardanPrecios() throws Exception {
        String gtin = code();
        Store a = newStore(), b = newStore();
        // Factura de la tienda A (sin producto emparejado: vale la descripción del proveedor, limpia).
        int n = contributions.recordInvoice(a.tenantId(), List.of(new MasterContributionService.InvoiceLine(gtin, "GALLETA SODA X 6 REF 9981", null),
                new MasterContributionService.InvoiceLine("123", "sin codigo valido", null)));
        assertThat(n).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM master_products WHERE barcode = ?", String.class, gtin)).isEqualTo("EN_REVISION");
        assertThat(jdbc.queryForObject("SELECT origin FROM master_contributions WHERE barcode = ?", String.class, gtin)).isEqualTo("FACTURA");
        // Tienda B emparejó la línea con su producto (su nombre vale más). 1,5 + 1,5 = 3 → activo, aunque estén en prueba.
        long pb = product(b.ownerToken(), "Galleta Soda x 6 Saltín", code(), null);
        contributions.recordInvoice(b.tenantId(), List.of(new MasterContributionService.InvoiceLine(gtin, "GALL SODA 6", pb)));
        JsonNode item = api.get("/api/master-catalog/code/" + gtin, newStore().ownerToken()).expect(200).json();
        assertThat(item.get("status").asText()).isEqualTo("ACTIVO");
        assertThat(item.get("displayName").asText()).isEqualTo("Galleta Soda x 6 Saltín");
        // Ninguna columna de precios, costos ni proveedor.
        List<String> cols = jdbc.queryForList("SELECT column_name FROM information_schema.columns WHERE table_name IN ('master_contributions', 'master_products')",
                String.class);
        assertThat(cols).noneMatch(c -> c.contains("price") || c.contains("cost") || c.contains("supplier") || c.contains("invoice"));
    }

    @Test
    void lasImportacionesYLosCatalogosActualesAportan() throws Exception {
        Store s = newStore();
        String imported = code(), existing = code(), invalid = "7702367001028";
        String csv = "nombre;codigo_barras;precio\nChocolatina Jet Cookies;" + imported + ";1500\nCosa rara;" + invalid + ";900\n";
        api.post("/api/products/import", s.ownerToken(), Map.of("csv", csv)).expect(200);
        assertThat(jdbc.queryForObject("SELECT origin FROM master_contributions WHERE barcode = ? AND tenant_id = ?", String.class, imported, s.tenantId()))
                .isEqualTo("IMPORTACION");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM master_contributions WHERE barcode = ?", Integer.class, invalid)).isZero();

        // Producto que la tienda ya tenía: lo recoge la tarea de catálogos actuales.
        long p = product(s.ownerToken(), "Arepa Boyacense Doña Paisa", existing, null);
        assertThat(p).isPositive();
        jdbc.update("UPDATE master_jobs SET last_run = NULL WHERE name = 'BACKFILL'");
        jobs.run("BACKFILL", true);
        assertThat(jdbc.queryForObject("SELECT origin FROM master_contributions WHERE barcode = ? AND tenant_id = ?", String.class, existing, s.tenantId()))
                .isEqualTo("CATALOGO_ACTUAL");
        // Una tienda que no aporta, no aporta.
        Store off = newStore();
        jdbc.update("UPDATE store_settings SET share_catalog = false WHERE tenant_id = ?", off.tenantId());
        String c3 = code();
        product(off.ownerToken(), "Producto privado de la tienda", c3, null);
        jdbc.update("UPDATE master_jobs SET last_run = NULL WHERE name = 'BACKFILL'");
        jobs.run("BACKFILL", true);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM master_contributions WHERE barcode = ?", Integer.class, c3)).isZero();
    }

    @Test
    void elSuperAdminImportaListasConVistaPreviaYCreaUnoPorUno() throws Exception {
        String a = code(), b = code();
        String csv = "EAN;Descripción;Marca;Contenido\n"
                + a + ";GASEOSA UVA LITRO;Postobón;1 L\n"
                + a + ";repetido;;\n"
                + "7702367001028;codigo malo;;\n"
                + b + ";Aguardiente Antioqueño Tapa Azul (sin azúcar) media 375 ml;FLA;\n"
                + "7702367001029;Atún ya en la base;;\n";
        JsonNode pre = platform(post("/api/platform/master-catalog/import"), Map.of("csv", csv, "apply", false));
        assertThat(pre.get("applied").asBoolean()).isFalse();
        assertThat(pre.get("news").size()).isEqualTo(1);
        assertThat(pre.get("duplicates").size()).isEqualTo(1);
        assertThat(pre.get("invalid").size()).isEqualTo(1);
        assertThat(pre.get("existing").size()).isEqualTo(1);
        assertThat(pre.get("pendingMatches").size()).isEqualTo(1);
        // Nada guardado todavía.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM master_products WHERE barcode = ?", Integer.class, a)).isZero();

        // Sin nombre de la fuente no se guarda.
        mvc.perform(post("/api/platform/master-catalog/import").header("X-Platform-Key", KEY).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("csv", csv, "apply", true)))).andExpect(status().isBadRequest());
        JsonNode done = platform(post("/api/platform/master-catalog/import"), Map.of("csv", csv, "apply", true, "sourceLabel", "Lista de prueba"));
        assertThat(done.get("created").asInt()).isEqualTo(1);
        assertThat(done.get("pendingFilled").asInt()).isEqualTo(1);
        String token = newStore().ownerToken();
        JsonNode g = api.get("/api/master-catalog/code/" + a, token).expect(200).json();
        assertThat(g.get("displayName").asText()).isEqualTo("Gaseosa Uva Litro Postobón 1 L");
        assertThat(api.get("/api/master-catalog/code/" + b, token).expect(200).json().get("displayName").asText()).contains("Tapa Azul").contains("media");

        // Uno por uno, y sale de faltantes.
        String c = code();
        api.get("/api/master-catalog/code/" + c, token).expect(404);
        platform(post("/api/platform/master-catalog/items"), Map.of("barcode", c, "name", "Bocadillo veleño lonja", "brand", "Doña Fanny"));
        assertThat(api.get("/api/master-catalog/code/" + c, token).expect(200).json().get("brand").asText()).isEqualTo("Doña Fanny");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM master_misses WHERE barcode = ?", Integer.class, c)).isZero();
        mvc.perform(post("/api/platform/master-catalog/items").header("X-Platform-Key", KEY).contentType(MediaType.APPLICATION_JSON)
                .content("{\"barcode\":\"7702367001028\",\"name\":\"x malo\"}")).andExpect(status().isBadRequest());
    }

    @Test
    void lasTiendasCompartenFotosYElPanelLasPuedeQuitar() throws Exception {
        // Un código de la base sin foto.
        String c = code();
        platform(post("/api/platform/master-catalog/items"), Map.of("barcode", c, "name", "Panela redonda La Abuela"));
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(800, 600, java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img, "png", bo);
        String photo = "data:image/png;base64," + Base64.getEncoder().encodeToString(bo.toByteArray());
        Store s = newStore();
        long p = product(s.ownerToken(), "Panela redonda", c, photo);
        api.get("/api/master-catalog/photo/" + c, s.ownerToken()).expect(404);
        JsonNode r = api.post("/api/master-catalog/photo-share", s.ownerToken(), Map.of("productId", p)).expect(200).json();
        assertThat(r.get("shared").asBoolean()).isTrue();
        JsonNode got = api.get("/api/master-catalog/photo/" + c, newStore().ownerToken()).expect(200).json();
        assertThat(got.get("dataUrl").asText()).startsWith("data:image/jpeg;base64,");
        // La segunda vez ya no (la base ya tiene foto).
        assertThat(api.post("/api/master-catalog/photo-share", s.ownerToken(), Map.of("productId", p)).json().get("shared").asBoolean()).isFalse();
        // El Super Admin la quita.
        JsonNode list = platform(get("/api/platform/master-catalog/photos"), null);
        long id = 0;
        for (JsonNode ph : list) if (c.equals(ph.get("barcode").asText())) id = ph.get("id").asLong();
        platform(put("/api/platform/master-catalog/photos/" + id), Map.of("status", "RECHAZADO"));
        api.get("/api/master-catalog/photo/" + c, s.ownerToken()).expect(404);
        // Otra tienda no puede compartir la foto de un producto ajeno.
        api.post("/api/master-catalog/photo-share", newStore().ownerToken(), Map.of("productId", p)).expect(200);
    }

    @Test
    void elTableroMideCoberturaFuentesYFaltantes() throws Exception {
        String t1 = newStore().ownerToken(), t2 = newStore().ownerToken();
        String missing = code();
        api.get("/api/master-catalog/code/7702367001029", t1).expect(200);
        api.get("/api/master-catalog/code/" + missing, t1).expect(404);
        api.get("/api/master-catalog/code/" + missing, t2).expect(404);
        JsonNode sum = platform(get("/api/platform/master-catalog/summary"), null);
        assertThat(sum.get("coverage").size()).isGreaterThan(0);
        assertThat(sum.get("bySource").toString()).contains("ARCHIVO");
        boolean found = false;
        for (JsonNode m : sum.get("topMisses")) if (missing.equals(m.get("barcode").asText())) found = m.get("stores").asInt() == 2;
        assertThat(found).isTrue();
        // Arreglar nombres en MAYÚSCULAS.
        String c = code();
        platform(post("/api/platform/master-catalog/items"), Map.of("barcode", c, "name", "MANI SALADO"));
        jdbc.update("UPDATE master_products SET display_name = 'MANI SALADO' WHERE barcode = ?", c);
        assertThat(platform(post("/api/platform/master-catalog/fix-caps"), null).get("fixed").asInt()).isGreaterThan(0);
        assertThat(jdbc.queryForObject("SELECT display_name FROM master_products WHERE barcode = ?", String.class, c)).isEqualTo("Mani Salado");
    }
}
