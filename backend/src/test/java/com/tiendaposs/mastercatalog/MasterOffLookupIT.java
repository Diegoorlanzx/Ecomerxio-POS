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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Consulta en vivo a Open Food Facts (simulado) cuando un código no está en el catálogo maestro. */
@TestPropertySource(properties = "tp.test=off-lookup")   // contexto propio (además del @MockBean)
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
        return "299" + String.format("%010d", ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L));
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
}
