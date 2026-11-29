package com.tiendaposs.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.tiendaposs.support.AbstractIntegrationTest;
import com.tiendaposs.support.Api;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Empleados sin correo que entran con PIN desde los equipos autorizados del negocio, y alta rápida de varios. */
class PinLoginIT extends AbstractIntegrationTest {

    @org.springframework.beans.factory.annotation.Autowired
    org.springframework.jdbc.core.JdbcTemplate jdbc;

    Api api;
    Store store;
    String owner;
    long meseroRole, ownerRole;

    @BeforeEach
    void setUp() throws Exception {
        api = new Api(mvc, json);
        store = newStore();
        owner = store.ownerToken();
        jdbc.update("UPDATE tenants SET plan = 'PRO' WHERE id = ?", store.tenantId());
        api.put("/api/settings/pos/modules", owner,
                "{\"businessType\":\"RESTAURANTE\",\"modules\":[\"RESTAURANTE\",\"CUENTAS_ABIERTAS\"]}").expect(200);
        for (JsonNode r : api.get("/api/roles", owner).expect(200).json()) {
            if ("MESERO".equals(r.path("systemCode").asText())) meseroRole = r.get("id").asLong();
            if ("DUENO".equals(r.path("systemCode").asText())) ownerRole = r.get("id").asLong();
        }
        assertThat(meseroRole).isPositive();
    }

    private String enroll() throws Exception {
        return api.post("/api/auth/devices", owner, "{\"name\":\"Tablet meseros\"}").expect(200).json().get("token").asText();
    }

    @Test
    void threeWaitersAtOnceEachWithTheirOwnPinAndOnlyTheirOwnTables() throws Exception {
        JsonNode created = api.post("/api/users/quick", owner,
                "{\"roleIds\":[%d],\"names\":[\"Ana\",\"Beto\",\"Caro\"]}".formatted(meseroRole)).expect(200).json();
        assertThat(created).hasSize(3);
        for (JsonNode c : created) {
            assertThat(c.get("pin").asText()).matches("[0-9]{4}");
            assertThat(c.get("user").get("hasPin").asBoolean()).isTrue();
            assertThat(c.get("user").get("email") == null || c.get("user").get("email").isNull()).isTrue();
        }
        // Repetidos en la misma lista: no.
        api.post("/api/users/quick", owner, "{\"roleIds\":[%d],\"names\":[\"Dani\",\"dani\"]}".formatted(meseroRole)).expect(400);
        // Un dueño sin correo: no.
        api.post("/api/users/quick", owner, "{\"roleIds\":[%d],\"names\":[\"Eva\"]}".formatted(ownerRole)).expect(400);

        String device = enroll();
        JsonNode staff = api.post("/api/auth/device/staff", null, "{\"deviceToken\":\"%s\"}".formatted(device)).expect(200).json();
        assertThat(staff.get("staff")).hasSize(3); // el dueño no aparece: entra con su contraseña
        assertThat(staff.get("deviceName").asText()).isEqualTo("Tablet meseros");

        long ana = created.get(0).get("user").get("id").asLong(), beto = created.get(1).get("user").get("id").asLong();
        String anaPin = created.get(0).get("pin").asText(), betoPin = created.get(1).get("pin").asText();
        String anaToken = api.post("/api/auth/pin-login", null, "{\"deviceToken\":\"%s\",\"userId\":%d,\"pin\":\"%s\"}".formatted(device, ana, anaPin))
                .expect(200).json().get("token").asText();
        String betoToken = api.post("/api/auth/pin-login", null, "{\"deviceToken\":\"%s\",\"userId\":%d,\"pin\":\"%s\"}".formatted(device, beto, betoPin))
                .expect(200).json().get("token").asText();

        // Cada uno con su perfil: Ana abre una mesa y Beto no puede tocarla.
        long mesa = api.post("/api/restaurant/tables", owner, "{\"name\":\"Mesa 1\",\"seats\":4}").expect(200).json().get("id").asLong();
        long acc = api.post("/api/restaurant/tables/" + mesa + "/open", anaToken, "{}").expect(200).json().get("id").asLong();
        assertThat(api.get("/api/auth/me", anaToken).json().get("fullName").asText()).isEqualTo("Ana");
        api.get("/api/pos/accounts/" + acc, betoToken).expect(403);
        // Y no administran el equipo.
        api.get("/api/users", anaToken).expect(403);
    }

    @Test
    void pinOnlyWorksFromAnAuthorizedDeviceAndLocksAfterMistakes() throws Exception {
        long id = api.post("/api/users", owner, "{\"fullName\":\"Luis\",\"pin\":\"4829\",\"roleIds\":[%d]}".formatted(meseroRole)).expect(201).json().get("id").asLong();
        // PIN obvio o sin forma de entrar: no.
        api.post("/api/users", owner, "{\"fullName\":\"Mal\",\"pin\":\"1234\",\"roleIds\":[%d]}".formatted(meseroRole)).expect(400);
        api.post("/api/users", owner, "{\"fullName\":\"Nadie\",\"roleIds\":[%d]}".formatted(meseroRole)).expect(400);

        String login = "{\"deviceToken\":\"%s\",\"userId\":%d,\"pin\":\"%s\"}";
        // Sin equipo autorizado (o con uno inventado) no entra.
        api.post("/api/auth/pin-login", null, login.formatted("inventado", id, "4829")).expect(401);
        String device = enroll();
        api.post("/api/auth/pin-login", null, login.formatted(device, id, "4829")).expect(200);
        // El dueño no entra por PIN aunque tenga uno.
        long ownerId = api.get("/api/auth/me", owner).json().get("id").asLong();
        api.post("/api/auth/pin-login", null, login.formatted(device, ownerId, "4829")).expect(401);

        // 5 PIN equivocados bloquean; el dueño lo desbloquea poniéndole un PIN nuevo.
        for (int i = 0; i < 5; i++) api.post("/api/auth/pin-login", null, login.formatted(device, id, "9071")).expect(401);
        api.post("/api/auth/pin-login", null, login.formatted(device, id, "4829")).expect(429);
        api.post("/api/users/" + id + "/pin", owner, "{\"pin\":\"5173\"}").expect(200);
        api.post("/api/auth/pin-login", null, login.formatted(device, id, "5173")).expect(200);
        // Sin correo no se le puede quitar el PIN.
        api.post("/api/users/" + id + "/pin", owner, "{\"pin\":\"\"}").expect(400);

        // Quitar el equipo: deja de servir.
        long deviceId = api.get("/api/auth/devices", owner).expect(200).json().get(0).get("id").asLong();
        api.call("DELETE", "/api/auth/devices/" + deviceId, owner, null).expect(204);
        api.post("/api/auth/pin-login", null, login.formatted(device, id, "5173")).expect(401);
        api.post("/api/auth/device/staff", null, "{\"deviceToken\":\"%s\"}".formatted(device)).expect(401);

        // Un equipo de otra tienda no sirve para entrar a esta.
        Store other = newStore();
        String otherDevice = api.post("/api/auth/devices", other.ownerToken(), "{}").expect(200).json().get("token").asText();
        api.post("/api/auth/pin-login", null, login.formatted(otherDevice, id, "5173")).expect(401);
    }

    @Test
    void anEmployeeCanHaveEmailAndPinAndTheOldWayStillWorks() throws Exception {
        api.post("/api/users", owner, """
                {"fullName":"Sara Caja","email":"sara@pin.test","password":"Clave2026x","pin":"7391","roleIds":[%d]}""".formatted(meseroRole)).expect(201);
        api.post("/api/auth/login", null, "{\"email\":\"sara@pin.test\",\"password\":\"Clave2026x\"}").expect(200);
        // Con correo, la contraseña sigue siendo obligatoria.
        api.post("/api/users", owner, "{\"fullName\":\"Sin clave\",\"email\":\"sinclave@pin.test\",\"roleIds\":[%d]}".formatted(meseroRole)).expect(400);
    }
}
