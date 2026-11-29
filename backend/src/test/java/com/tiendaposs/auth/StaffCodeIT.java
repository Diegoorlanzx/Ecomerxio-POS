package com.tiendaposs.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.tiendaposs.support.AbstractIntegrationTest;
import com.tiendaposs.support.Api;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * PIN fijo que sirve en cualquier equipo: el empleado escribe UNA vez el código del negocio en un equipo nuevo y desde
 * ahí entra con su nombre y su PIN. Modo estricto, cambio de código, PIN únicos, "olvidé mi PIN" y tope de 15.
 */
class StaffCodeIT extends AbstractIntegrationTest {

    @org.springframework.beans.factory.annotation.Autowired
    org.springframework.jdbc.core.JdbcTemplate jdbc;

    Api api;
    Store store;
    String owner;
    long meseroRole;

    @BeforeEach
    void setUp() throws Exception {
        api = new Api(mvc, json);
        store = newStore();
        owner = store.ownerToken();
        api.put("/api/settings/pos/modules", owner,
                "{\"businessType\":\"RESTAURANTE\",\"modules\":[\"RESTAURANTE\",\"CUENTAS_ABIERTAS\"]}").expect(200);
        for (JsonNode r : api.get("/api/roles", owner).expect(200).json()) {
            if ("MESERO".equals(r.path("systemCode").asText())) meseroRole = r.get("id").asLong();
        }
    }

    private String join(String code, int status) throws Exception {
        Api.Res r = api.post("/api/auth/join", null, "{\"code\":\"%s\",\"deviceName\":\"Celular Android\"}".formatted(code)).expect(status);
        return status == 200 ? r.json().get("token").asText() : null;
    }

    private Api.Res pinLogin(String device, long userId, String pin) throws Exception {
        return api.post("/api/auth/pin-login", null, "{\"deviceToken\":\"%s\",\"userId\":%d,\"pin\":\"%s\"}".formatted(device, userId, pin));
    }

    @Test
    void anyDeviceWithTheBusinessCodeAndTheSamePinAlways() throws Exception {
        JsonNode access = api.get("/api/auth/team-access", owner).expect(200).json();
        String code = access.get("code").asText();
        assertThat(code).matches("[A-Z0-9]{4}-[A-Z0-9]{4}");
        assertThat(access.get("devicesOnly").asBoolean()).isFalse();
        assertThat(access.get("idleMinutes").asInt()).isEqualTo(2);
        assertThat(access.get("maxUsers").asInt()).isEqualTo(15);
        // El código no cambia solo.
        assertThat(api.get("/api/auth/team-access", owner).json().get("code").asText()).isEqualTo(code);

        long juan = api.post("/api/users", owner, "{\"fullName\":\"Juan\",\"pin\":\"4829\",\"roleIds\":[%d]}".formatted(meseroRole)).expect(201).json().get("id").asLong();

        // Código mal escrito: no. En minúsculas y sin guion: sí.
        join("ZZZZ-9999", 400);
        String phone = join(code.toLowerCase().replace("-", ""), 200);
        String tablet = join(code, 200);
        JsonNode staff = api.post("/api/auth/device/staff", null, "{\"deviceToken\":\"%s\"}".formatted(phone)).expect(200).json();
        assertThat(staff.get("staff").findValuesAsText("fullName")).containsExactly("Juan");
        assertThat(staff.get("idleMinutes").asInt()).isEqualTo(2);

        // El mismo PIN en los dos equipos.
        pinLogin(phone, juan, "4829").expect(200);
        pinLogin(tablet, juan, "4829").expect(200);
        JsonNode user = null;
        for (JsonNode u : api.get("/api/users", owner).json()) if (u.get("id").asLong() == juan) user = u;
        assertThat(user.get("lastLoginDevice").asText()).isEqualTo("Celular Android");
        JsonNode devices = api.get("/api/auth/devices", owner).expect(200).json();
        assertThat(devices).hasSize(2);
        assertThat(devices.get(0).get("viaCode").asBoolean()).isTrue();
        assertThat(devices.get(0).get("lastUserName").asText()).isEqualTo("Juan");

        // Código nuevo: el viejo ya no agrega equipos, pero los que ya entraron siguen.
        String newCode = api.post("/api/auth/team-access/code", owner, null).expect(200).json().get("code").asText();
        assertThat(newCode).isNotEqualTo(code);
        join(code, 400);
        pinLogin(phone, juan, "4829").expect(200);

        // Desactivado: su sesión abierta muere de inmediato y ya no aparece ni entra.
        String session = pinLogin(phone, juan, "4829").expect(200).json().get("token").asText();
        api.get("/api/auth/me", session).expect(200);
        api.post("/api/users/" + juan + "/deactivate", owner, null).expect(200);
        api.get("/api/auth/me", session).expect(401);
        assertThat(api.post("/api/auth/device/staff", null, "{\"deviceToken\":\"%s\"}".formatted(phone)).json().get("staff")).isEmpty();
    }

    @Test
    void strictModeOnlyLetsAuthorizedDevicesIn() throws Exception {
        String code = api.get("/api/auth/team-access", owner).json().get("code").asText();
        long ana = api.post("/api/users", owner, "{\"fullName\":\"Ana\",\"pin\":\"5173\",\"roleIds\":[%d]}".formatted(meseroRole)).expect(201).json().get("id").asLong();
        String byCode = join(code, 200);
        String authorized = api.post("/api/auth/devices", owner, "{\"name\":\"Caja\"}").expect(200).json().get("token").asText();

        JsonNode after = api.put("/api/auth/team-access", owner, "{\"devicesOnly\":true,\"idleMinutes\":5}").expect(200).json();
        assertThat(after.get("devicesOnly").asBoolean()).isTrue();
        assertThat(after.get("idleMinutes").asInt()).isEqualTo(5);
        join(code, 400);
        pinLogin(byCode, ana, "5173").expect(401);
        pinLogin(authorized, ana, "5173").expect(200);
        api.put("/api/auth/team-access", owner, "{\"idleMinutes\":500}").expect(400);
        // Al apagarlo, el código vuelve a servir.
        api.put("/api/auth/team-access", owner, "{\"devicesOnly\":false}").expect(200);
        join(code, 200);
    }

    @Test
    void twoPeopleCannotShareAPin() throws Exception {
        api.post("/api/users", owner, "{\"fullName\":\"Ana\",\"pin\":\"5173\",\"roleIds\":[%d]}".formatted(meseroRole)).expect(201);
        Api.Res dup = api.post("/api/users", owner, "{\"fullName\":\"Beto\",\"pin\":\"5173\",\"roleIds\":[%d]}".formatted(meseroRole)).expect(400);
        assertThat(dup.json().get("fields").get("pin").asText()).contains("otra persona");
        long beto = api.post("/api/users", owner, "{\"fullName\":\"Beto\",\"pin\":\"6284\",\"roleIds\":[%d]}".formatted(meseroRole)).expect(201).json().get("id").asLong();
        api.post("/api/users/" + beto + "/pin", owner, "{\"pin\":\"5173\"}").expect(400);
        api.post("/api/users/" + beto + "/pin", owner, "{\"pin\":\"6284\"}").expect(200); // el suyo mismo, sí

        // Un PIN viejo (sin huella) también cuenta.
        jdbc.update("UPDATE users SET pin_fingerprint = NULL WHERE id = ?", beto);
        api.post("/api/users", owner, "{\"fullName\":\"Caro\",\"pin\":\"6284\",\"roleIds\":[%d]}".formatted(meseroRole)).expect(400);

        // El alta rápida reparte PIN distintos.
        JsonNode quick = api.post("/api/users/quick", owner, "{\"roleIds\":[%d],\"names\":[\"D1\",\"D2\",\"D3\",\"D4\",\"D5\",\"D6\"]}".formatted(meseroRole)).expect(200).json();
        assertThat(quick.findValuesAsText("pin")).doesNotHaveDuplicates().doesNotContain("5173", "6284");
    }

    @Test
    void forgottenPinAndLockoutReachTheOwner() throws Exception {
        String code = api.get("/api/auth/team-access", owner).json().get("code").asText();
        long luis = api.post("/api/users", owner, "{\"fullName\":\"Luis\",\"pin\":\"7391\",\"roleIds\":[%d]}".formatted(meseroRole)).expect(201).json().get("id").asLong();
        String device = join(code, 200);

        api.post("/api/auth/pin-forgot", null, "{\"deviceToken\":\"%s\",\"userId\":%d}".formatted(device, luis)).expect(204);
        api.post("/api/auth/pin-forgot", null, "{\"deviceToken\":\"bad\",\"userId\":%d}".formatted(luis)).expect(401);
        for (int i = 0; i < 5; i++) pinLogin(device, luis, "1357").expect(401);
        pinLogin(device, luis, "7391").expect(429);

        JsonNode inbox = api.get("/api/notifications", owner).expect(200).json().get("items");
        assertThat(inbox.findValuesAsText("title")).contains("Luis olvidó su PIN", "Luis quedó bloqueado 15 min");
        assertThat(inbox.findValuesAsText("type")).contains("ACCESO_EMPLEADOS");
    }
}
