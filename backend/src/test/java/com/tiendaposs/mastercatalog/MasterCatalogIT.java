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

import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Catálogo maestro (docs/PLAN_CATALOGO_MAESTRO.md): carga del archivo, búsqueda por código y por nombre, "ya está en tu
 * tienda", categorías, paquetes iniciales, aportes con aprobación por varias tiendas, privacidad, curaduría y API pública.
 */
@TestPropertySource(properties = "app.platform.admin-key=llave-catalogo-123")
class MasterCatalogIT extends AbstractIntegrationTest {

    private static final String KEY = "llave-catalogo-123";

    @Autowired
    JdbcTemplate jdbc;

    Api api;
    Store store;
    String owner;

    @BeforeEach
    void setUp() throws Exception {
        api = new Api(mvc, json);
        store = newStore();
        owner = store.ownerToken();
    }

    /** Un código EAN-13 al azar que no existe en la base (prefijo 299: uso interno, nunca está en Open Food Facts). */
    private static String randomCode() {
        // Código EAN-13 válido (prefijo 7709 + 8 dígitos al azar + dígito de control) que no está en la base.
        return MasterText.withCheckDigit("7709" + String.format("%08d", ThreadLocalRandom.current().nextLong(10_000_000L, 99_999_999L)));
    }

    private long createProduct(String token, String name, String barcode, Long categoryId) throws Exception {
        Map<String, Object> body = new java.util.HashMap<>(Map.of("name", name, "unit", "UNIDAD",
                "presentations", List.of(Map.of("name", "Unidad", "factor", 1, "barcode", barcode, "price", 2500, "isBase", true))));
        if (categoryId != null) body.put("categoryId", categoryId);
        return api.post("/api/products", token, body).expect(201).json().get("id").asLong();
    }

    private JsonNode created(String token, long productId, Long masterId, String relation) throws Exception {
        Map<String, Object> body = new java.util.HashMap<>();
        body.put("productId", productId);
        if (masterId != null) body.put("masterId", masterId);
        if (relation != null) body.put("relation", relation);
        return api.post("/api/master-catalog/created", token, body).expect(200).json();
    }

    /** Sugerencias por nombre (param() evita que los espacios se codifiquen dos veces). */
    private JsonNode search(String token, String q) throws Exception {
        return body(mvc.perform(get("/api/master-catalog/search").param("q", q).header("Authorization", bearer(token)))
                .andExpect(status().isOk()));
    }

    /** El servidor omite los campos vacíos del JSON. */
    private static boolean absent(JsonNode n, String field) {
        return n.path(field).isMissingNode() || n.path(field).isNull();
    }

    private void markPaid(Store s) {
        jdbc.update("UPDATE tenants SET paid_until = now() + interval '30 days' WHERE id = ?", s.tenantId());
    }

    @Test
    void elArchivoSeCargaYSeBuscaPorCodigoYPorNombre() throws Exception {
        Long rows = jdbc.queryForObject("SELECT count(*) FROM master_products WHERE source <> 'TIENDAS'", Long.class);
        assertThat(rows).isGreaterThan(9000);

        // Código de barras real (Van Camps, Open Food Facts).
        JsonNode atun = api.get("/api/master-catalog/code/7702367001029", owner).expect(200).json();
        assertThat(atun.get("displayName").asText()).contains("Van Camps");
        assertThat(atun.get("codeType").asText()).isEqualTo("REAL");
        assertThat(absent(atun, "inStoreProductId")).isTrue();

        // Código interno de fruver.
        JsonNode tomate = api.get("/api/master-catalog/code/1001", owner).expect(200).json();
        assertThat(tomate.get("unit").asText()).isEqualTo("LIBRA");
        assertThat(tomate.get("codeType").asText()).isEqualTo("INTERNO");

        // Código que no está: 404 y queda anotado como faltante.
        String missing = randomCode();
        api.get("/api/master-catalog/code/" + missing, owner).expect(404);
        api.get("/api/master-catalog/code/" + missing, owner).expect(404);
        assertThat(jdbc.queryForObject("SELECT misses FROM master_misses WHERE barcode = ?", Integer.class, missing)).isEqualTo(2);

        // Por nombre: varias palabras, sin tildes, en cualquier orden.
        JsonNode r = search(owner, "antioqueno azul media");
        assertThat(r.size()).isGreaterThan(0);
        assertThat(r.get(0).get("displayName").asText()).contains("Antioqueño").contains("Tapa Azul").contains("375");
        assertThat(r.get(0).get("codeType").asText()).isEqualTo("PENDIENTE");
        // Primero lo que empieza con lo escrito.
        JsonNode t = search(owner, "tomate");
        assertThat(t.get(0).get("displayName").asText().toLowerCase()).startsWith("tomate");
        assertThat(t.size()).isLessThanOrEqualTo(8);
        // Una letra no busca.
        assertThat(search(owner, "a").size()).isZero();
        // Sin permiso de editar productos: no.
        String cajero = newEmployee(store, "CAJERO");
        api.get("/api/master-catalog/search?q=tomate", cajero).expect(403);
    }

    @Test
    void marcaLoQueYaEstaEnLaTiendaYResuelveCategorias() throws Exception {
        JsonNode cat = api.post("/api/master-catalog/category", owner, Map.of("path", "Licores: Cervezas")).expect(200).json();
        assertThat(cat.get("name").asText()).isEqualTo("Licores › Cervezas");
        // La segunda vez devuelve la misma (no duplica).
        assertThat(api.post("/api/master-catalog/category", owner, Map.of("path", "Licores: Cervezas")).json().get("id").asLong())
                .isEqualTo(cat.get("id").asLong());
        // "Lacteos" de la tienda sirve para "Lácteos".
        long lacteos = api.post("/api/categories", owner, Map.of("name", "Lacteos")).expect(201).json().get("id").asLong();
        assertThat(api.post("/api/master-catalog/category", owner, Map.of("path", "Lácteos")).json().get("id").asLong()).isEqualTo(lacteos);

        long pid = createProduct(owner, "Atún Van Camps lo que sea", "7702367001029", null);
        JsonNode atun = api.get("/api/master-catalog/code/7702367001029", owner).expect(200).json();
        assertThat(atun.get("inStoreProductId").asLong()).isEqualTo(pid);
        // Otra tienda no lo ve como suyo.
        Store other = newStore();
        assertThat(absent(api.get("/api/master-catalog/code/7702367001029", other.ownerToken()).json(), "inStoreProductId")).isTrue();
    }

    @Test
    void paquetesInicialesCreanConCodigoCortoYSinPrecioQuedanInactivos() throws Exception {
        JsonNode packs = api.get("/api/master-catalog/packs", owner).expect(200).json();
        JsonNode frutas = null;
        for (JsonNode p : packs) if ("FRUTAS".equals(p.get("code").asText())) frutas = p;
        assertThat(frutas).isNotNull();
        assertThat(frutas.get("suggested").asBoolean()).isTrue(); // perfil TIENDA
        long id1 = frutas.get("items").get(0).get("masterId").asLong();
        long id2 = frutas.get("items").get(1).get("masterId").asLong();
        String code1 = frutas.get("items").get(0).get("code").asText();

        JsonNode res = api.post("/api/master-catalog/packs/apply", owner,
                Map.of("items", List.of(Map.of("masterId", id1, "price", 3200), Map.of("masterId", id2)))).expect(200).json();
        assertThat(res.get("created").asInt()).isEqualTo(2);
        assertThat(res.get("inactive").asInt()).isEqualTo(1);

        JsonNode list = api.get("/api/products?q=" + code1, owner).expect(200).json().get("items");
        assertThat(list.size()).isEqualTo(1);
        assertThat(list.get(0).get("unit").asText()).isIn("LIBRA", "UNIDAD");
        assertThat(list.get(0).get("plu").asText()).isEqualTo(code1);
        assertThat(list.get(0).get("status").asText()).isEqualTo("ACTIVE");
        assertThat(list.get(0).get("categoryName").asText()).isEqualTo("Frutas");

        // La segunda vez ya no los crea (ya están en la tienda) y salen marcados.
        JsonNode again = api.post("/api/master-catalog/packs/apply", owner, Map.of("items", List.of(Map.of("masterId", id1, "price", 3200))))
                .expect(200).json();
        assertThat(again.get("created").asInt()).isZero();
        assertThat(again.get("skipped").asInt()).isEqualTo(1);
    }

    @Test
    void codigoNuevoPasaAlCatalogoCuandoVariasTiendasCoinciden() throws Exception {
        String code = randomCode();
        Store a = newStore(), b = newStore(), c = newStore(), d = newStore();
        markPaid(a);
        markPaid(b);
        // Tienda A crea el producto a mano: queda EN_REVISION, solo ella lo ve.
        long pa = createProduct(a.ownerToken(), "Gaseosa Kola Roman 400 ml", code, null);
        assertThat(created(a.ownerToken(), pa, null, null).get("contribution").asText()).isEqualTo("NUEVO");
        assertThat(api.get("/api/master-catalog/code/" + code, a.ownerToken()).expect(200).json().get("status").asText()).isEqualTo("EN_REVISION");
        api.get("/api/master-catalog/code/" + code, b.ownerToken()).expect(404);

        // B (pagada) con nombre parecido: 2 puntos, todavía no.
        created(b.ownerToken(), createProduct(b.ownerToken(), "kola roman gaseosa", code, null), null, null);
        api.get("/api/master-catalog/code/" + code, c.ownerToken()).expect(404);
        // C en prueba con un nombre que no tiene nada que ver: no suma.
        created(c.ownerToken(), createProduct(c.ownerToken(), "Jabón Rey barra", code, null), null, null);
        api.get("/api/master-catalog/code/" + code, d.ownerToken()).expect(404);
        // D en prueba con nombre parecido: 2,5 puntos... y otra tienda en prueba más: 3 → aprobado.
        created(d.ownerToken(), createProduct(d.ownerToken(), "Kola Roman 400ml", code, null), null, null);
        Store e = newStore();
        created(e.ownerToken(), createProduct(e.ownerToken(), "Gaseosa Kola Roman", code, null), null, null);

        Store f = newStore();
        JsonNode now = api.get("/api/master-catalog/code/" + code, f.ownerToken()).expect(200).json();
        assertThat(now.get("status").asText()).isEqualTo("ACTIVO");
        assertThat(now.get("displayName").asText()).isEqualTo("Gaseosa Kola Roman 400 ml"); // el nombre más completo
        assertThat(now.get("source").asText()).isEqualTo("TIENDAS");

        // Nunca se guardan precios ni datos de la tienda en el aporte.
        List<String> cols = jdbc.queryForList("SELECT column_name FROM information_schema.columns WHERE table_name = 'master_contributions'", String.class);
        assertThat(cols).noneMatch(x -> x.contains("price") || x.contains("cost") || x.contains("stock"));
        cols = jdbc.queryForList("SELECT column_name FROM information_schema.columns WHERE table_name = 'master_products'", String.class);
        assertThat(cols).noneMatch(x -> x.contains("price") || x.contains("cost") || x.contains("stock"));
    }

    @Test
    void elCodigoDeUnLicorPendienteSeLlenaConDosTiendas() throws Exception {
        String code = randomCode();
        JsonNode lic = search(owner, "ron medellin anejo 3 anos media").get(0);
        assertThat(lic.get("codeType").asText()).isEqualTo("PENDIENTE");
        long masterId = lic.get("id").asLong();
        markPaid(store);
        long p = createProduct(owner, lic.get("displayName").asText(), code, null);
        assertThat(created(owner, p, masterId, null).get("contribution").asText()).isEqualTo("CODIGO_PENDIENTE");
        assertThat(created(owner, p, masterId, null).get("event").asText()).isEqualTo("AUTOLLENADO"); // repetir no suma
        Store b = newStore();
        markPaid(b);
        created(b.ownerToken(), createProduct(b.ownerToken(), "Ron Medellín media", code, null), masterId, null);
        JsonNode now = api.get("/api/master-catalog/code/" + code, newStore().ownerToken()).expect(200).json();
        assertThat(now.get("id").asLong()).isEqualTo(masterId);
        assertThat(now.get("codeType").asText()).isEqualTo("REAL");
    }

    @Test
    void laTiendaPuedeNoAportarYElUsoSeCuenta() throws Exception {
        JsonNode mods = api.get("/api/settings/pos/modules", owner).expect(200).json();
        assertThat(mods.get("shareCatalog").asBoolean()).isTrue();
        api.put("/api/settings/pos/modules", owner, Map.of("businessType", mods.get("businessType").asText(),
                "modules", json.convertValue(mods.get("enabled"), List.class), "shareCatalog", false)).expect(200);
        String code = randomCode();
        long p = createProduct(owner, "Producto propio de la tienda", code, null);
        JsonNode r = created(owner, p, null, null);
        assertThat(r.get("event").asText()).isEqualTo("MANUAL");
        assertThat(absent(r, "contribution")).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM master_contributions WHERE barcode = ?", Integer.class, code)).isZero();
        // Un producto de otra tienda no se puede reportar.
        Store other = newStore();
        api.post("/api/master-catalog/created", other.ownerToken(), Map.of("productId", p)).expect(404);
    }

    @Test
    void curaduriaYApiPublica() throws Exception {
        mvc.perform(get("/api/platform/master-catalog/summary")).andExpect(status().isUnauthorized());
        JsonNode sum = body(mvc.perform(get("/api/platform/master-catalog/summary").header("X-Platform-Key", KEY)).andExpect(status().isOk()));
        assertThat(sum.get("versions").size()).isGreaterThan(0);

        // Aporte en revisión → el Super Admin lo aprueba a mano con nombre corregido.
        String code = randomCode();
        long p = createProduct(owner, "galletas raras", code, null);
        created(owner, p, null, null);
        JsonNode queue = body(mvc.perform(get("/api/platform/master-catalog/review").header("X-Platform-Key", KEY)).andExpect(status().isOk()));
        long id = 0;
        for (JsonNode q : queue) if (code.equals(q.get("barcode").asText())) id = q.get("id").asLong();
        assertThat(id).isPositive();
        mvc.perform(put("/api/platform/master-catalog/items/" + id).header("X-Platform-Key", KEY).contentType(MediaType.APPLICATION_JSON)
                .content("{\"displayName\":\"Galletas Raras Surtidas 300 g\",\"status\":\"ACTIVO\"}")).andExpect(status().isOk());
        JsonNode now = api.get("/api/master-catalog/code/" + code, newStore().ownerToken()).expect(200).json();
        assertThat(now.get("displayName").asText()).isEqualTo("Galletas Raras Surtidas 300 g");

        // API pública: sin llave no; con llave sí (y nunca muestra lo EN_REVISION).
        mvc.perform(get("/api/public/catalog/v1/barcode/7702367001029")).andExpect(status().isUnauthorized());
        JsonNode k = body(mvc.perform(post("/api/platform/master-catalog/api-keys").header("X-Platform-Key", KEY)
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Tienda en línea\",\"dailyLimit\":100}")).andExpect(status().isOk()));
        String apiKey = k.get("key").asText();
        JsonNode pub = body(mvc.perform(get("/api/public/catalog/v1/barcode/7702367001029").header("X-Api-Key", apiKey)).andExpect(status().isOk()));
        assertThat(pub.get("data").get("name").asText()).contains("Van Camps");
        assertThat(pub.get("license").asText()).isEqualTo("ODbL 1.0");
        JsonNode search = body(mvc.perform(get("/api/public/catalog/v1/search?q=tomate").header("X-Api-Key", apiKey)).andExpect(status().isOk()));
        assertThat(search.get("data").size()).isGreaterThan(0);
        // Llave desactivada: no.
        mvc.perform(put("/api/platform/master-catalog/api-keys/" + k.get("id").asLong()).header("X-Platform-Key", KEY)
                .contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}")).andExpect(status().isOk());
        mvc.perform(get("/api/public/catalog/v1/barcode/7702367001029").header("X-Api-Key", apiKey)).andExpect(status().isUnauthorized());

        // Copia sin internet: trae lo activo (no los pendientes).
        JsonNode snap = api.get("/api/master-catalog/snapshot", owner).expect(200).json();
        assertThat(snap.get("rows").size()).isGreaterThan(9000);
        assertThat(snap.get("fields").get(1).asText()).isEqualTo("barcode");
    }
}
