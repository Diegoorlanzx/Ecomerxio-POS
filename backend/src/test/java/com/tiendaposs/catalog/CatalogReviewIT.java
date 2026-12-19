package com.tiendaposs.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.tiendaposs.support.AbstractIntegrationTest;
import com.tiendaposs.support.Api;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Productos que vinieron del catálogo maestro (filtro "por revisar") y cambios masivos de categorías. */
class CatalogReviewIT extends AbstractIntegrationTest {

    Api api;
    String owner;

    @BeforeEach
    void setUp() throws Exception {
        api = new Api(mvc, json);
        owner = newStore().ownerToken();
    }

    long category(String name, Long parentId) throws Exception {
        Map<String, Object> body = new java.util.HashMap<>(Map.of("name", name));
        if (parentId != null) body.put("parentId", parentId);
        return api.post("/api/categories", owner, body).expect(201).json().get("id").asLong();
    }

    long product(String name, Long categoryId) throws Exception {
        Map<String, Object> body = new java.util.HashMap<>(Map.of("name", name, "unit", "UNIDAD",
                "presentations", List.of(Map.of("name", "Unidad", "factor", 1, "price", 2500, "isBase", true))));
        if (categoryId != null) body.put("categoryId", categoryId);
        return api.post("/api/products", owner, body).expect(201).json().get("id").asLong();
    }

    JsonNode pending() throws Exception {
        return api.get("/api/products?review=PENDIENTE&size=100", owner).expect(200).json();
    }

    JsonNode categories() throws Exception {
        return api.get("/api/categories", owner).expect(200).json();
    }

    JsonNode cat(long id) throws Exception {
        for (JsonNode c : categories()) if (c.get("id").asLong() == id) return c;
        return null;
    }

    @Test
    void productosDelCatalogoQuedanPorRevisarHastaQueLaTiendaLosRevisa() throws Exception {
        JsonNode packs = api.get("/api/master-catalog/packs", owner).expect(200).json();
        JsonNode frutas = null;
        for (JsonNode p : packs) if ("FRUTAS".equals(p.get("code").asText())) frutas = p;
        assertThat(frutas).isNotNull();
        List<Map<String, Object>> items = new ArrayList<>();
        for (int i = 0; i < 3; i++) items.add(Map.of("masterId", frutas.get("items").get(i).get("masterId").asLong(), "price", 3000));
        api.post("/api/master-catalog/packs/apply", owner, Map.of("items", items)).expect(200);
        long propio = product("Arepa de la casa", null);

        JsonNode list = pending();
        assertThat(list.get("total").asInt()).isEqualTo(3);
        for (JsonNode p : list.get("items")) assertThat(p.get("catalogReview").asText()).isEqualTo("PENDIENTE");
        JsonNode mine = api.get("/api/products/" + propio, owner).expect(200).json();
        assertThat(mine.has("catalogReview")).isFalse();

        // Con categoría elegida, "por revisar" solo trae los de esa categoría (y de sus subcategorías).
        long cat = list.get("items").get(0).get("categoryId").asLong();
        assertThat(api.get("/api/products?review=PENDIENTE&categoryId=" + cat, owner).expect(200).json().get("total").asInt()).isEqualTo(3);
        long otra = api.post("/api/categories", owner, Map.of("name", "Otra categoría")).expect(201).json().get("id").asLong();
        assertThat(api.get("/api/products?review=PENDIENTE&categoryId=" + otra, owner).expect(200).json().get("total").asInt()).isZero();
        JsonNode catDto = null;
        for (JsonNode c : api.get("/api/categories", owner).expect(200).json()) if (c.get("id").asLong() == cat) catDto = c;
        if (catDto != null && catDto.hasNonNull("parentId")) {
            long parent = catDto.get("parentId").asLong();
            assertThat(api.get("/api/products?review=PENDIENTE&categoryId=" + parent, owner).expect(200).json().get("total").asInt()).isEqualTo(3);
        }

        // Editarlo en su formulario lo deja revisado.
        JsonNode first = list.get("items").get(0);
        JsonNode pres = first.get("presentations").get(0);
        api.put("/api/products/" + first.get("id").asLong(), owner, Map.of("name", "Banano criollo", "unit", first.get("unit").asText(),
                "categoryId", first.get("categoryId").asLong(),
                "presentations", List.of(Map.of("id", pres.get("id").asLong(), "name", "Unidad", "factor", 1, "price", 3000, "isBase", true))))
                .expect(200);
        assertThat(api.get("/api/products/" + first.get("id").asLong(), owner).expect(200).json().get("catalogReview").asText()).isEqualTo("REVISADO");
        assertThat(pending().get("total").asInt()).isEqualTo(2);

        // "Marcar como revisados" en masa (el producto propio no cambia).
        List<Long> ids = new ArrayList<>();
        for (JsonNode p : pending().get("items")) ids.add(p.get("id").asLong());
        ids.add(propio);
        JsonNode r = api.post("/api/products/bulk", owner, Map.of("productIds", ids, "action", "REVISADO")).expect(200).json();
        assertThat(r.get("updated").asInt()).isEqualTo(2);
        assertThat(pending().get("total").asInt()).isZero();
        assertThat(api.get("/api/products/" + propio, owner).expect(200).json().has("catalogReview")).isFalse();
    }

    @Test
    void subcategoriasPasanAPrincipalesYSeJuntanSiYaExisteEseNombre() throws Exception {
        long lacteos = category("Lácteos", null);
        long leches = category("Leches", lacteos);
        long quesos = category("Quesos", lacteos);
        long quesosTop = category("quesos", null);
        long leche = product("Leche entera", leches);
        long queso = product("Queso campesino", quesos);

        JsonNode r = api.post("/api/categories/bulk", owner, Map.of("categoryIds", List.of(leches, quesos, lacteos), "action", "PRINCIPAL"))
                .expect(200).json();
        assertThat(r.get("changed").asInt()).isEqualTo(2);
        assertThat(r.get("moved").asInt()).isEqualTo(1);
        assertThat(r.get("skipped").size()).isEqualTo(1); // Lácteos ya era principal

        assertThat(cat(leches).has("parentId")).isFalse();
        assertThat(cat(quesos)).isNull(); // se juntó con la principal "quesos"
        assertThat(api.get("/api/products/" + leche, owner).expect(200).json().get("categoryId").asLong()).isEqualTo(leches);
        assertThat(api.get("/api/products/" + queso, owner).expect(200).json().get("categoryId").asLong()).isEqualTo(quesosTop);
    }

    @Test
    void unirMueveProductosDeLasElegidasYSusSubcategoriasYEliminarSoloBorraVacias() throws Exception {
        long bebidas = category("Bebidas", null);
        long gaseosas = category("Gaseosas", bebidas);
        long jugos = category("Jugos", null);
        long destino = category("Bebidas frías", null);
        long vacia = category("Sin uso", null);
        long g = product("Gaseosa cola", gaseosas);
        long b = product("Agua", bebidas);
        long j = product("Jugo de mora", jugos);

        JsonNode r = api.post("/api/categories/bulk", owner, Map.of("categoryIds", List.of(bebidas, jugos), "action", "UNIR", "targetId", destino))
                .expect(200).json();
        assertThat(r.get("changed").asInt()).isEqualTo(2);
        assertThat(r.get("moved").asInt()).isEqualTo(3);
        for (long id : List.of(g, b, j)) {
            assertThat(api.get("/api/products/" + id, owner).expect(200).json().get("categoryId").asLong()).isEqualTo(destino);
        }
        assertThat(cat(bebidas)).isNull();
        assertThat(cat(gaseosas)).isNull();
        assertThat(cat(jugos)).isNull();

        api.post("/api/categories/bulk", owner, Map.of("categoryIds", List.of(destino), "action", "UNIR")).expect(400);

        JsonNode del = api.post("/api/categories/bulk", owner, Map.of("categoryIds", List.of(vacia, destino), "action", "ELIMINAR"))
                .expect(200).json();
        assertThat(del.get("changed").asInt()).isEqualTo(1);
        assertThat(del.get("skipped").get(0).asText()).contains("Bebidas frías");
        assertThat(cat(vacia)).isNull();
        assertThat(cat(destino)).isNotNull();
    }
}
