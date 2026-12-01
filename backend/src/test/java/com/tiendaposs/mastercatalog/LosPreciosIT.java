package com.tiendaposs.mastercatalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.tiendaposs.support.AbstractIntegrationTest;
import com.tiendaposs.support.Api;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Los Precios (simulado): reconoce códigos que no están en la base ni en Open Food Facts; los precios se ignoran. */
class LosPreciosIT extends AbstractIntegrationTest {

    @MockBean
    LosPreciosClient client;

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    MasterJobsService jobs;

    Api api;

    @BeforeEach
    void setUp() {
        api = new Api(mvc, json);
        when(client.configured()).thenReturn(true);
        when(client.item(anyString(), any())).thenReturn(Optional.empty());
    }

    private static String code() {
        return MasterText.withCheckDigit("7709" + String.format("%08d", ThreadLocalRandom.current().nextLong(10_000_000L, 99_999_999L)));
    }

    private JsonNode j(String s) throws Exception {
        return json.readTree(s);
    }

    @Test
    void reconoceUnCodigoNuevoYNoGuardaPrecios() throws Exception {
        String c = code();
        when(client.item(eq(c), any())).thenReturn(Optional.of(j("{\"Producto\":\"Azúcar Blanca\",\"Marca\":\"Riopaila\",\"Tamaño\":1000.000,"
                + "\"Unidad\":\"g\",\"Complemento\":null,\"CódigoEAN13\":\"" + c + "\",\"ÍtemsTiendas\":[{\"Tienda\":\"D1\",\"Precio\":2300.0}]}")));
        String t = newStore().ownerToken();
        JsonNode item = api.get("/api/master-catalog/code/" + c, t).expect(200).json();
        assertThat(item.get("displayName").asText()).isEqualTo("Azúcar Blanca Riopaila 1000 g");
        assertThat(item.get("source").asText()).isEqualTo("LOSPRECIOS");
        assertThat(item.get("category").asText()).isEqualTo("Azúcar, panela y endulzantes");
        // Ninguna tabla guarda precios de Los Precios.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.tables WHERE table_name LIKE '%price%' AND table_name LIKE 'master%'",
                Integer.class)).isZero();
        // La segunda vez sale de la base, sin volver a preguntar.
        api.get("/api/master-catalog/code/" + c, newStore().ownerToken()).expect(200);
        verify(client, times(1)).item(eq(c), any());
    }

    @Test
    void siNoLoTieneNoRepiteLaConsultaYSinClaveNoPregunta() throws Exception {
        String c = code();
        String t = newStore().ownerToken();
        api.get("/api/master-catalog/code/" + c, t).expect(404);
        api.get("/api/master-catalog/code/" + c, t).expect(404);
        verify(client, times(1)).item(eq(c), any());
        when(client.configured()).thenReturn(false);
        String d = code();
        api.get("/api/master-catalog/code/" + d, t).expect(404);
        verify(client, never()).item(eq(d), any());
    }

    @Test
    void laTareaSemanalRecorreLosCatalogosDeLasTiendas() throws Exception {
        String a = code(), b = code();
        when(client.stores(any())).thenReturn(Optional.of(j("[{\"Nombre\":\"D1\",\"ID\":1},{\"Nombre\":\"Ara\",\"ID\":2}]")));
        when(client.store(eq(1L), any(), eq(1))).thenReturn(Optional.of(j("{\"Nombre\":\"D1\",\"Ítems\":[{\"Producto\":\"Galletas de Soda\",\"Marca\":\"Saltín Noel\","
                + "\"Tamaño\":300,\"Unidad\":\"g\",\"CódigoEAN13\":\"" + a + "\"},{\"Producto\":\"Sin código\",\"CódigoEAN13\":null}]}")));
        when(client.store(eq(2L), any(), eq(1))).thenReturn(Optional.of(j("{\"Nombre\":\"Ara\",\"Ítems\":[{\"Producto\":\"Leche Entera\",\"Marca\":\"Alquería\","
                + "\"Tamaño\":1100,\"Unidad\":\"ml\",\"CódigoEAN13\":\"" + b + "\"}]}")));
        when(client.store(anyLong(), any(), intThat(p -> p > 1))).thenReturn(Optional.of(j("{\"Ítems\":[]}")));
        String note = jobs.run("LOSPRECIOS_SYNC", true);
        assertThat(note).startsWith("2 productos nuevos").contains("2 tiendas");
        assertThat(jdbc.queryForObject("SELECT display_name FROM master_products WHERE barcode = ?", String.class, a)).isEqualTo("Galletas de Soda Saltín Noel 300 g");
        assertThat(jdbc.queryForObject("SELECT origin FROM master_products WHERE barcode = ?", String.class, b)).isEqualTo("LOSPRECIOS");
        assertThat(jobs.status().stream().filter(s -> "LOSPRECIOS_SYNC".equals(s.get("name"))).findFirst().orElseThrow().get("configured")).isEqualTo(true);
        assertThat(LosPreciosService.quantity(j("1.500"), "L")).isEqualTo("1.5 L");
        assertThat(List.of(1)).isNotEmpty();
    }
}
