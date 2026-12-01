package com.tiendaposs.mastercatalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.tiendaposs.support.AbstractIntegrationTest;
import com.tiendaposs.support.Api;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Consulta en vivo a Open Food Facts (simulado) cuando un código no está en el catálogo maestro. */
@TestPropertySource(properties = {"tp.test=off-lookup", "app.master-catalog.off-user=ecomerxio-test", "app.master-catalog.off-password=x", "app.master-catalog.off-search-pause-ms=0"})   // contexto propio (además del @MockBean)
class MasterOffLookupIT extends AbstractIntegrationTest {

    static {
        System.setProperty("tp.offLookup", "true");
    }

    @org.junit.jupiter.api.AfterAll
    static void apagar() {
        System.clearProperty("tp.offLookup");
    }

    @MockBean
    MasterOffClient client;

    @Autowired
    JdbcTemplate jdbc;

    Api api;

    @BeforeEach
    void setUp() {
        api = new Api(mvc, json);
        when(client.product(anyString(), anyString())).thenReturn(Optional.empty());
    }

    private static String code() {
        // Código EAN-13 válido (prefijo 7709 + 8 dígitos al azar + dígito de control) que no está en la base.
        return MasterText.withCheckDigit("7709" + String.format("%08d", ThreadLocalRandom.current().nextLong(10_000_000L, 99_999_999L)));
    }

    private JsonNode product(String body) throws Exception {
        return json.readTree(body);
    }

    @Test
    void siNoEstaEnLaBaseLoTraeDeOpenFoodFactsYLoGuardaParaTodos() throws Exception {
        String code = code();
        when(client.product(eq("world.openfoodfacts.org"), eq(code))).thenReturn(Optional.of(product(
                "{\"product_name_es\":\"atun en agua lomitos\",\"brands\":\"Calvo,Otra\",\"quantity\":\"160 g\","
                        + "\"categories_tags\":[\"en:canned-foods\",\"en:fishes\"],\"image_front_url\":\"https://images.openfoodfacts.org/x.jpg\"}")));

        String a = newStore().ownerToken();
        JsonNode item = api.get("/api/master-catalog/code/" + code, a).expect(200).json();
        assertThat(item.get("displayName").asText()).isEqualTo("Atun en Agua Lomitos Calvo 160 g");
        assertThat(item.get("brand").asText()).isEqualTo("Calvo");
        assertThat(item.get("category").asText()).isEqualTo("Atún y enlatados de mar");
        assertThat(item.get("source").asText()).isEqualTo("OFF");
        assertThat(item.get("status").asText()).isEqualTo("ACTIVO");
        assertThat(jdbc.queryForObject("SELECT live_lookup FROM master_products WHERE barcode = ?", Boolean.class, code)).isTrue();

        // Otra tienda lo encuentra en la base sin volver a preguntar.
        api.get("/api/master-catalog/code/" + code, newStore().ownerToken()).expect(200);
        verify(client, times(1)).product("world.openfoodfacts.org", code);
        // Y aparece en las sugerencias por nombre.
        JsonNode s = body(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/master-catalog/search")
                .param("q", "lomitos calvo").header("Authorization", bearer(a))));
        assertThat(s.toString()).contains(code);
    }

    @Test
    void siNoEstaEnNingunLadoNoRepiteLaConsultaEnCadaEscaneo() throws Exception {
        String code = code();
        String t = newStore().ownerToken();
        api.get("/api/master-catalog/code/" + code, t).expect(404);
        api.get("/api/master-catalog/code/" + code, t).expect(404);
        verify(client, times(1)).product("world.openfoodfacts.org", code);
        verify(client, times(1)).product("world.openbeautyfacts.org", code);
        assertThat(jdbc.queryForObject("SELECT misses FROM master_misses WHERE barcode = ?", Integer.class, code)).isEqualTo(2);
    }

    @Test
    void aseoDesdeOpenBeautyFactsYCodigosInternosNoSalen() throws Exception {
        String code = code();
        when(client.product(eq("world.openbeautyfacts.org"), eq(code))).thenReturn(Optional.of(product(
                "{\"product_name\":\"Desodorante en barra Rexona\",\"brands\":\"Rexona\",\"quantity\":\"50 g\"}")));
        JsonNode item = api.get("/api/master-catalog/code/" + code, newStore().ownerToken()).expect(200).json();
        assertThat(item.get("category").asText()).isEqualTo("Aseo personal: Desodorantes");
        assertThat(item.get("source").asText()).isEqualTo("OBF");
        // Un código corto (PLU) o algo que no es código de barras no sale a internet.
        api.get("/api/master-catalog/code/123", newStore().ownerToken()).expect(404);
        verify(client, never()).product(anyString(), eq("123"));
    }

    @Test
    void clasificaComoLaBase() {
        assertThat(MasterCategorizer.categorize("OFF", "Atún en agua", List.of("en:waters"))).isEqualTo("Atún y enlatados de mar");
        assertThat(MasterCategorizer.categorize("OFF", "Salchicha Zenu BBQ ron", List.of())).isEqualTo("Carnes y embutidos");
        assertThat(MasterCategorizer.categorize("OFF", "Cerveza Águila lata", List.of())).isEqualTo("Licores: Cervezas");
        assertThat(MasterCategorizer.categorize("OFF", "Chicharrón de cerdo", List.of())).isNotEqualTo("Licores: Rones");
        assertThat(MasterCategorizer.categorize("OFF", "Club Colombia Roja", List.of("en:alcoholic-beverages"))).isEqualTo("Licores: Cervezas");
        assertThat(MasterCategorizer.categorize("OFF", "Galletas de avena", List.of())).isEqualTo("Galletas y ponqués");
        assertThat(MasterCategorizer.displayName("CREMA DE LECHE", "Alpina", "200 ml")).isEqualTo("Crema de Leche Alpina 200 ml");
    }

    @Autowired
    MasterJobsService jobs;

    @Test
    void laSincronizacionSemanalTraeLoNuevoDeColombia() throws Exception {
        String a = code(), b = code();
        when(client.search(org.mockito.ArgumentMatchers.contains("en:colombia"), eq(1), anyInt(), eq("-last_modified_t"))).thenReturn(Optional.of(product(
                "{\"page_count\":1,\"hits\":[{\"code\":\"" + a + "\",\"product_name\":\"Bocadillo Veleño Lonja\",\"brands\":[\"xx:dona-fanny\"],"
                        + "\"quantity\":\"250 g\",\"last_modified_t\":1800000000},{\"code\":\"7702367001028\",\"product_name\":\"codigo malo\"}]}")));
        when(client.search(org.mockito.ArgumentMatchers.contains("en:ecuador"), eq(1), anyInt(), anyString())).thenReturn(Optional.of(product(
                "{\"page_count\":1,\"hits\":[{\"code\":\"" + b + "\",\"product_name\":\"Café molido tradicional\",\"brands\":[\"sello-rojo\"]}]}")));
        String note = jobs.run("OFF_SYNC", true);
        assertThat(note).startsWith("2 productos nuevos");
        assertThat(jdbc.queryForObject("SELECT display_name FROM master_products WHERE barcode = ?", String.class, a)).isEqualTo("Bocadillo Veleño Lonja Dona Fanny 250 g");
        assertThat(jdbc.queryForObject("SELECT origin FROM master_products WHERE barcode = ?", String.class, b)).isEqualTo("OFF_SYNC");
        assertThat(jdbc.queryForObject("SELECT cursor_ts FROM master_jobs WHERE name = 'OFF_SYNC'", Long.class)).isEqualTo(1800000000L);
        // Pausada no corre sola (pero sí a mano).
        jobs.setEnabled("OFF_SYNC", false);
        assertThat(jobs.run("OFF_SYNC", false)).isEqualTo("pausada");
        jobs.setEnabled("OFF_SYNC", true);
    }

    @Test
    void elBuscadorPorNombreCompletaConOpenFoodFactsSiLaBaseTraePoco() throws Exception {
        String c = code();
        when(client.search(org.mockito.ArgumentMatchers.contains("zzqx unico"), anyInt(), anyInt(), org.mockito.ArgumentMatchers.isNull())).thenReturn(Optional.of(product(
                "{\"hits\":[{\"code\":\"" + c + "\",\"product_name\":\"Zzqx unico importado\",\"brands\":[\"acme\"],\"quantity\":\"100 g\"}]}")));
        String t = newStore().ownerToken();
        JsonNode r = body(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/master-catalog/search")
                .param("q", "zzqx unico").header("Authorization", bearer(t))));
        assertThat(r.size()).isEqualTo(1);
        assertThat(r.get(0).get("status").asText()).isEqualTo("OPEN_FOOD_FACTS");
        assertThat(r.get(0).path("id").isMissingNode() || r.get(0).path("id").isNull()).isTrue();
        // Al elegirlo, la app pide el código y queda guardado en la base.
        when(client.product(eq("world.openfoodfacts.org"), eq(c))).thenReturn(Optional.of(product("{\"product_name\":\"Zzqx unico importado\",\"brands\":\"Acme\"}")));
        assertThat(api.get("/api/master-catalog/code/" + c, t).expect(200).json().get("id").asLong()).isPositive();
    }

    @Test
    void loAprobadoEnEcomerxioSeSubeAOpenFoodFacts() throws Exception {
        String c = code();
        jdbc.update("INSERT INTO master_products (barcode, code_type, name, display_name, name_search, unit, source, status, origin, uses) "
                + "VALUES (?, 'REAL', 'Mantecada casera', 'Mantecada casera', 'mantecada casera', 'UNIDAD', 'TIENDAS', 'ACTIVO', 'FACTURA', 100000)", c);
        when(client.write(anyString(), anyString(), org.mockito.ArgumentMatchers.anyMap())).thenReturn(null);
        String note = jobs.run("OFF_UPLOAD", true);
        assertThat(note).contains("subidos");
        assertThat(jdbc.queryForObject("SELECT status FROM master_off_uploads WHERE barcode = ?", String.class, c)).isEqualTo("SUBIDO");
        verify(client).write(eq("ecomerxio-test"), eq("x"), org.mockito.ArgumentMatchers.argThat(m -> c.equals(m.get("code"))
                && "Colombia".equals(m.get("countries")) && "Mantecada casera".equals(m.get("product_name_es"))));
        // No se vuelve a subir.
        jobs.run("OFF_UPLOAD", true);
        verify(client, times(1)).write(anyString(), anyString(), org.mockito.ArgumentMatchers.argThat(m -> c.equals(m.get("code"))));
    }

    @Test
    void primeroLoQueSeVendeEnColombia() throws Exception {
        String fr = MasterText.withCheckDigit("30176" + String.format("%07d", java.util.concurrent.ThreadLocalRandom.current().nextLong(1_000_000L, 9_999_999L)));
        String co = code();
        when(client.product(eq("world.openfoodfacts.org"), eq(fr))).thenReturn(Optional.of(product(
                "{\"product_name\":\"Qwzx crema untable avellanas\",\"countries_tags\":[\"en:france\"]}")));
        when(client.product(eq("world.openfoodfacts.org"), eq(co))).thenReturn(Optional.of(product(
                "{\"product_name\":\"Qwzx crema untable avellanas criolla\",\"countries_tags\":[\"en:colombia\"]}")));
        String t = newStore().ownerToken();
        api.get("/api/master-catalog/code/" + fr, t).expect(200);
        api.get("/api/master-catalog/code/" + co, t).expect(200);
        assertThat(jdbc.queryForObject("SELECT in_colombia FROM master_products WHERE barcode = ?", Boolean.class, fr)).isFalse();
        assertThat(jdbc.queryForObject("SELECT in_colombia FROM master_products WHERE barcode = ?", Boolean.class, co)).isTrue();
        // Aunque el francés empieza igual y es más corto, sale primero el que se vende en Colombia.
        JsonNode r = body(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/master-catalog/search")
                .param("q", "qwzx crema").header("Authorization", bearer(t))));
        assertThat(r.get(0).get("barcode").asText()).isEqualTo(co);
        assertThat(r.get(1).get("barcode").asText()).isEqualTo(fr);
    }
}
