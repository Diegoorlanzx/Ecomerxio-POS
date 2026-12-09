package com.tiendaposs.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.tiendaposs.support.AbstractIntegrationTest;
import com.tiendaposs.support.Api;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Códigos de barras internos (fruver y productos sin código de fábrica). */
class InternalBarcodeIT extends AbstractIntegrationTest {

    Api api;
    String owner;

    @BeforeEach
    void setUp() throws Exception {
        api = new Api(mvc, json);
        owner = newStore().ownerToken();
    }

    JsonNode product(String name, String unit, String barcode) throws Exception {
        String code = barcode == null ? "" : ",\"barcode\":\"" + barcode + "\"";
        return api.post("/api/products", owner, """
                {"name":"%s","unit":"%s","presentations":[{"name":"Unidad","factor":1,"price":3000,"isBase":true%s}]}"""
                .formatted(name, unit, code)).expect(201).json();
    }

    @Test
    void generatesValidUniqueCodesAndSkipsProductsThatHaveOne() throws Exception {
        String first = api.get("/api/products/internal-barcode/next", owner).expect(200).json().get("code").asText();
        assertThat(first).hasSize(13).startsWith("299");
        assertThat(InternalBarcodeService.check(first.substring(0, 12))).isEqualTo(first.charAt(12) - '0');

        // El código sugerido se guarda con el producto; el siguiente ya es otro.
        JsonNode tomate = product("Tomate", "KILOGRAMO", first);
        String second = api.get("/api/products/internal-barcode/next", owner).expect(200).json().get("code").asText();
        assertThat(second).isNotEqualTo(first);

        JsonNode papa = product("Papa", "KILOGRAMO", null);
        JsonNode cilantro = product("Cilantro atado", "UNIDAD", null);
        JsonNode gaseosa = product("Gaseosa", "UNIDAD", "7702004003508");
        JsonNode r = api.post("/api/products/internal-barcodes", owner, "{\"productIds\":[%d,%d,%d,%d]}"
                .formatted(tomate.get("id").asLong(), papa.get("id").asLong(), cilantro.get("id").asLong(), gaseosa.get("id").asLong()))
                .expect(200).json();
        assertThat(r.get("assigned").asInt()).isEqualTo(2);
        assertThat(r.get("skipped").asInt()).isEqualTo(2);
        String papaCode = r.get("codes").get(0).get("code").asText();
        String cilantroCode = r.get("codes").get(1).get("code").asText();
        assertThat(papaCode).isNotEqualTo(cilantroCode).isNotEqualTo(first).startsWith("299");

        // Se escanea como cualquier código.
        assertThat(api.get("/api/products/barcode/" + papaCode, owner).expect(200).json().get("name").asText()).isEqualTo("Papa");
        // El de fábrica no se toca.
        assertThat(api.get("/api/products/barcode/7702004003508", owner).expect(200).json().get("name").asText()).isEqualTo("Gaseosa");
    }

    @Test
    void emptySelectionIsRejected() throws Exception {
        api.post("/api/products/internal-barcodes", owner, "{\"productIds\":[]}").expect(400);
    }
}
