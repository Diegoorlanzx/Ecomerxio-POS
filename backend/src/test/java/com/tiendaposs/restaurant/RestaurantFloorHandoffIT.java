package com.tiendaposs.restaurant;

import com.fasterxml.jackson.databind.JsonNode;
import com.tiendaposs.support.AbstractIntegrationTest;
import com.tiendaposs.support.Api;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Plano visual de mesas, comandas completas movidas de columna y cuenta cobrada por el mesero entregada a caja. */
class RestaurantFloorHandoffIT extends AbstractIntegrationTest {

    @org.springframework.beans.factory.annotation.Autowired
    org.springframework.jdbc.core.JdbcTemplate jdbc;

    Api api;
    Store store;
    String owner;
    long burger, cola;

    @BeforeEach
    void setUp() throws Exception {
        api = new Api(mvc, json);
        store = newStore();
        owner = store.ownerToken();
        jdbc.update("UPDATE tenants SET plan = 'PRO' WHERE id = ?", store.tenantId());
        api.put("/api/settings/pos/modules", owner,
                "{\"businessType\":\"RESTAURANTE\",\"modules\":[\"RESTAURANTE\",\"CUENTAS_ABIERTAS\"]}").expect(200);
        long platos = api.post("/api/categories", owner, "{\"name\":\"Platos\"}").expect(201).json().get("id").asLong();
        api.put("/api/restaurant/stations", owner, "{\"categories\":{\"%d\":\"COCINA\"}}".formatted(platos)).expect(200);
        burger = api.post("/api/products", owner, """
                {"name":"Hamburguesa","unit":"UNIDAD","categoryId":%d,"cost":8000,"initialStock":0,"trackStock":false,"taxRate":0,
                 "presentations":[{"name":"Unidad","factor":1,"price":20000,"isBase":true}]}""".formatted(platos)).expect(201).json()
                .get("presentations").get(0).get("id").asLong();
        cola = api.post("/api/products", owner, """
                {"name":"Gaseosa","unit":"UNIDAD","cost":1500,"initialStock":30,"taxRate":0,
                 "presentations":[{"name":"Unidad","factor":1,"price":4000,"isBase":true}]}""").expect(201).json()
                .get("presentations").get(0).get("id").asLong();
        api.put("/api/restaurant/settings", owner, "{\"tipsEnabled\":true,\"tipSuggestedPct\":10}").expect(200);
    }

    private long table(String name) throws Exception {
        return api.post("/api/restaurant/tables", owner, "{\"name\":\"%s\",\"seats\":4}".formatted(name)).expect(200).json().get("id").asLong();
    }

    private JsonNode tableOnFloor(String token, long id) throws Exception {
        for (JsonNode t : api.get("/api/restaurant/floor", token).expect(200).json().get("tables")) if (t.get("id").asLong() == id) return t;
        throw new AssertionError("mesa no encontrada");
    }

    @Test
    void theOwnerPlacesTablesOnThePlanAndChangesTheirShape() throws Exception {
        long m1 = table("Mesa 1"), m2 = table("Mesa 2");
        JsonNode fresh = tableOnFloor(owner, m1);
        assertThat(fresh.get("posX") == null || fresh.get("posX").isNull()).isTrue(); // sin ubicar
        assertThat(tableOnFloor(owner, m1).get("shape").asText()).isEqualTo("CUADRADA");

        api.put("/api/restaurant/layout", owner, """
                {"tables":[{"id":%d,"posX":12.5,"posY":30,"shape":"REDONDA"},{"id":%d,"posX":60,"posY":70}]}""".formatted(m1, m2)).expect(200);
        JsonNode t1 = tableOnFloor(owner, m1);
        assertThat(t1.get("posX").decimalValue()).isEqualByComparingTo("12.5");
        assertThat(t1.get("posY").decimalValue()).isEqualByComparingTo("30");
        assertThat(t1.get("shape").asText()).isEqualTo("REDONDA");
        assertThat(tableOnFloor(owner, m2).get("shape").asText()).isEqualTo("CUADRADA");

        // Fuera del plano, forma rara o mesa de otra tienda: no.
        api.put("/api/restaurant/layout", owner, "{\"tables\":[{\"id\":%d,\"posX\":120,\"posY\":30}]}".formatted(m1)).expect(400);
        api.put("/api/restaurant/layout", owner, "{\"tables\":[{\"id\":%d,\"posX\":10,\"posY\":30,\"shape\":\"ESTRELLA\"}]}".formatted(m1)).expect(400);
        Store other = newStore();
        jdbc.update("UPDATE tenants SET plan = 'PRO' WHERE id = ?", other.tenantId());
        api.put("/api/settings/pos/modules", other.ownerToken(), "{\"businessType\":\"RESTAURANTE\",\"modules\":[\"RESTAURANTE\",\"CUENTAS_ABIERTAS\"]}").expect(200);
        api.put("/api/restaurant/layout", other.ownerToken(), "{\"tables\":[{\"id\":%d,\"posX\":10,\"posY\":30}]}".formatted(m1)).expect(404);

        // El mesero no organiza el plano.
        String mesero = newEmployee(store, "MESERO");
        api.put("/api/restaurant/layout", mesero, "{\"tables\":[{\"id\":%d,\"posX\":10,\"posY\":30}]}".formatted(m1)).expect(403);
    }

    @Test
    void theKitchenMovesAWholeComandaAtOnce() throws Exception {
        long acc = api.post("/api/restaurant/tables/" + table("Mesa 1") + "/open", owner, "{}").json().get("id").asLong();
        api.post("/api/restaurant/accounts/" + acc + "/dishes", owner, "{\"presentationId\":%d,\"quantity\":1}".formatted(burger)).expect(200);
        api.post("/api/restaurant/accounts/" + acc + "/dishes", owner, "{\"presentationId\":%d,\"quantity\":1,\"note\":\"sin cebolla\"}".formatted(burger)).expect(200);
        api.post("/api/restaurant/accounts/" + acc + "/send", owner, null).expect(200);
        String cocina = newEmployee(store, "COCINA");
        JsonNode board = api.get("/api/restaurant/kitchen?station=COCINA", cocina).expect(200).json();
        assertThat(board).hasSize(2);
        String ids = board.get(0).get("id").asText() + "," + board.get(1).get("id").asText();

        JsonNode moved = api.post("/api/restaurant/kitchen/status", cocina, "{\"ids\":[%s],\"status\":\"LISTO\"}".formatted(ids)).expect(200).json();
        assertThat(moved).hasSize(2);
        for (JsonNode k : api.get("/api/restaurant/kitchen?station=COCINA", cocina).json()) assertThat(k.get("status").asText()).isEqualTo("LISTO");
        assertThat(tableOnFloor(owner, api.get("/api/pos/accounts/" + acc, owner).json().get("tableId").asLong()).get("state").asText()).isEqualTo("LISTO");

        // Estado no válido: no se mueve ninguno.
        api.post("/api/restaurant/kitchen/status", cocina, "{\"ids\":[%s],\"status\":\"VOLANDO\"}".formatted(ids)).expect(400);
        api.post("/api/restaurant/kitchen/status", cocina, "{\"ids\":[],\"status\":\"LISTO\"}").expect(400);
        // Y de vuelta a pendiente (se arrastró por error).
        api.post("/api/restaurant/kitchen/status", cocina, "{\"ids\":[%s],\"status\":\"PENDIENTE\"}".formatted(ids)).expect(200);
        for (JsonNode k : api.get("/api/restaurant/kitchen?station=COCINA", cocina).json()) assertThat(k.get("status").asText()).isEqualTo("PENDIENTE");
    }

    @Test
    void theWaiterCollectsAtTheTableAndTheCashierConfirms() throws Exception {
        String mesero = newEmployee(store, "MESERO");
        String otroMesero = newEmployee(store, "MESERO");
        String cajero = newEmployee(store, "CAJERO");
        long mesa = table("Mesa 5");
        long acc = api.post("/api/restaurant/tables/" + mesa + "/open", mesero, "{\"guests\":2}").expect(200).json().get("id").asLong();

        // Cuenta vacía: no hay nada que entregar.
        api.post("/api/restaurant/accounts/" + acc + "/handoff", mesero, "{\"method\":\"EFECTIVO\",\"received\":0}").expect(409);
        api.post("/api/restaurant/accounts/" + acc + "/dishes", mesero, "{\"presentationId\":%d,\"quantity\":1}".formatted(burger)).expect(200);
        api.post("/api/restaurant/accounts/" + acc + "/dishes", mesero, "{\"presentationId\":%d,\"quantity\":2}".formatted(cola)).expect(200);
        // Total 28.000. Lo recibido no alcanza (con la propina en efectivo) o el medio no es válido: no se entrega.
        api.post("/api/restaurant/accounts/" + acc + "/handoff", mesero, "{\"method\":\"EFECTIVO\",\"received\":28000,\"tip\":2800,\"tipMethod\":\"EFECTIVO\"}").expect(400);
        api.post("/api/restaurant/accounts/" + acc + "/handoff", mesero, "{\"method\":\"FIADO\"}").expect(400);
        api.post("/api/restaurant/accounts/" + acc + "/handoff", mesero, "{\"method\":\"BITCOIN\"}").expect(400);
        // Otro mesero no entrega mesas ajenas.
        api.post("/api/restaurant/accounts/" + acc + "/handoff", otroMesero, "{\"method\":\"EFECTIVO\",\"received\":50000}").expect(403);

        JsonNode s = api.post("/api/restaurant/accounts/" + acc + "/handoff", mesero,
                "{\"method\":\"EFECTIVO\",\"received\":50000,\"tip\":2800,\"tipMethod\":\"EFECTIVO\",\"note\":\"billete de 50\"}").expect(200).json();
        assertThat(s.get("status").asText()).isEqualTo("ABIERTA"); // la caja es la que cierra la venta
        JsonNode t = tableOnFloor(mesero, mesa);
        assertThat(t.get("state").asText()).isEqualTo("EN_CAJA");
        JsonNode h = t.get("accounts").get(0).get("handoff");
        assertThat(h.get("method").asText()).isEqualTo("EFECTIVO");
        assertThat(h.get("received").decimalValue()).isEqualByComparingTo("50000");
        assertThat(h.get("total").decimalValue()).isEqualByComparingTo("28000");
        assertThat(h.get("tip").decimalValue()).isEqualByComparingTo("2800");
        assertThat(h.get("note").asText()).isEqualTo("billete de 50");

        // La caja ve la cuenta en su lista; el mesero no tiene esa lista.
        api.get("/api/restaurant/handoffs", mesero).expect(403);
        JsonNode queue = api.get("/api/restaurant/handoffs", cajero).expect(200).json();
        assertThat(queue).hasSize(1);
        assertThat(queue.get(0).get("accountId").asLong()).isEqualTo(acc);
        assertThat(queue.get(0).get("label").asText()).isEqualTo("Mesa 5");

        // Deshacer y volver a entregar (el cliente cambió a tarjeta: lo recibido es el total).
        api.post("/api/restaurant/accounts/" + acc + "/handoff/cancel", mesero, null).expect(200);
        assertThat(api.get("/api/restaurant/handoffs", cajero).json()).isEmpty();
        assertThat(tableOnFloor(mesero, mesa).get("state").asText()).isEqualTo("POR_COBRAR");
        api.post("/api/restaurant/accounts/" + acc + "/handoff", mesero, "{\"method\":\"TARJETA\",\"received\":1,\"reference\":\"1234\"}").expect(200);
        JsonNode h2 = api.get("/api/restaurant/handoffs", cajero).json().get(0).get("handoff");
        assertThat(h2.get("received").decimalValue()).isEqualByComparingTo("28000");
        assertThat(h2.get("reference").asText()).isEqualTo("1234");

        // La caja confirma el cobro: la mesa queda libre y sale de la lista.
        long reg = api.post("/api/registers", owner, "{\"name\":\"Caja 2\"}").json().get("id").asLong();
        api.post("/api/shifts/open", cajero, "{\"registerId\":%d,\"openingCash\":0}".formatted(reg)).expect(200);
        api.post("/api/restaurant/accounts/" + acc + "/checkout", cajero,
                "{\"checkout\":{\"payments\":[{\"method\":\"TARJETA\",\"amount\":28000,\"reference\":\"1234\"}]}}").expect(200);
        assertThat(api.get("/api/restaurant/handoffs", cajero).json()).isEmpty();
        assertThat(tableOnFloor(mesero, mesa).get("state").asText()).isEqualTo("LIBRE");
    }
}
