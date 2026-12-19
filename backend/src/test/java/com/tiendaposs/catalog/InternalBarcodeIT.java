package com.tiendaposs.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.tiendaposs.support.AbstractIntegrationTest;
import com.tiendaposs.support.Api;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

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
    void ownCodesAreValidatedAndNeverOverwriteOrRepeat() throws Exception {
        JsonNode gaseosa = product("Gaseosa", "UNIDAD", "7702004003508");
        JsonNode pan = product("Pan aliñado", "UNIDAD", null);
        JsonNode queso = product("Queso", "KILOGRAMO", null);
        JsonNode papa = product("Papa", "KILOGRAMO", null);
        long panId = pan.get("id").asLong(), quesoId = queso.get("id").asLong(), papaId = papa.get("id").asLong();

        // En uso por otro producto, repetido en la lista, mal escrito y con el dígito de control equivocado.
        JsonNode chk = api.post("/api/products/internal-barcodes/check", owner, """
                {"items":[{"productId":%d,"code":"7702004003508"},{"productId":%d,"code":"PAN-01"},{"productId":%d,"code":"pan-01"},
                          {"productId":%d,"code":"a b"}]}""".formatted(panId, quesoId, papaId, panId)).expect(200).json();
        assertThat(chk.get("conflicts").size()).isEqualTo(3);
        assertThat(chk.get("conflicts").get(0).get("message").asText()).contains("Gaseosa");
        assertThat(api.post("/api/products/internal-barcodes/check", owner,
                "{\"items\":[{\"productId\":%d,\"code\":\"7702004003509\"}]}".formatted(panId)).expect(200).json()
                .get("conflicts").get(0).get("message").asText()).contains("último dígito");

        // Si uno no sirve, no se guarda ninguno.
        api.post("/api/products/internal-barcodes", owner, """
                {"items":[{"productId":%d,"code":"PAN-01"},{"productId":%d,"code":"7702004003508"}]}""".formatted(panId, quesoId)).expect(400);
        assertThat(api.get("/api/products/barcode/PAN-01", owner).status()).isEqualTo(404);

        // Código propio para unos y automático para otros; el de fábrica de la gaseosa no se toca.
        JsonNode r = api.post("/api/products/internal-barcodes", owner, """
                {"items":[{"productId":%d,"code":"PAN-01"},{"productId":%d},{"productId":%d,"code":"1001"},{"productId":%d,"code":"X999"}]}"""
                .formatted(panId, quesoId, papaId, gaseosa.get("id").asLong())).expect(200).json();
        assertThat(r.get("assigned").asInt()).isEqualTo(3);
        assertThat(r.get("skipped").asInt()).isEqualTo(1);
        assertThat(api.get("/api/products/barcode/PAN-01", owner).expect(200).json().get("name").asText()).isEqualTo("Pan aliñado");
        assertThat(api.get("/api/products/barcode/1001", owner).expect(200).json().get("name").asText()).isEqualTo("Papa");
        assertThat(api.get("/api/products/barcode/7702004003508", owner).expect(200).json().get("name").asText()).isEqualTo("Gaseosa");
        String quesoCode = r.get("codes").get(2).get("code").asText();
        assertThat(quesoCode).startsWith("299");
    }

    @Test
    void onlyOwnCodesAreListedAndCanBeChangedFactoryCodesCannot() throws Exception {
        JsonNode gaseosa = product("Gaseosa", "UNIDAD", "7702004003508");
        JsonNode pan = product("Pan", "UNIDAD", null);
        JsonNode papa = product("Papa", "KILOGRAMO", null);
        JsonNode cilantro = product("Cilantro", "UNIDAD", null);
        long panId = pan.get("id").asLong(), papaId = papa.get("id").asLong();
        api.post("/api/products/internal-barcodes", owner, """
                {"items":[{"productId":%d,"code":"PAN-01"},{"productId":%d}]}""".formatted(panId, papaId)).expect(200);

        JsonNode ids = api.get("/api/products/custom-codes", owner).expect(200).json().get("productIds");
        assertThat(ids.size()).isEqualTo(2);
        assertThat(ids.toString()).contains(String.valueOf(panId)).contains(String.valueOf(papaId))
                .doesNotContain(String.valueOf(gaseosa.get("id").asLong())).doesNotContain(String.valueOf(cilantro.get("id").asLong()));

        // Se cambia el propio; el viejo deja de servir y el nuevo lleva al producto.
        api.put("/api/products/" + panId + "/custom-code", owner, Map.of("code", "PAN-02")).expect(200);
        assertThat(api.get("/api/products/barcode/PAN-01", owner).status()).isEqualTo(404);
        assertThat(api.get("/api/products/barcode/PAN-02", owner).expect(200).json().get("name").asText()).isEqualTo("Pan");
        // No se puede poner uno que ya usa otro producto, ni tocar uno de fábrica.
        api.put("/api/products/" + panId + "/custom-code", owner, Map.of("code", "7702004003508")).expect(400);
        api.put("/api/products/" + gaseosa.get("id").asLong() + "/custom-code", owner, Map.of("code", "GAS-1")).expect(400);
        assertThat(api.get("/api/products/barcode/7702004003508", owner).expect(200).json().get("name").asText()).isEqualTo("Gaseosa");
    }

    @Test
    void emptySelectionIsRejected() throws Exception {
        api.post("/api/products/internal-barcodes", owner, "{\"productIds\":[]}").expect(400);
    }
}
