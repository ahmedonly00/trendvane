package com.trendvane.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.trendvane.IntegrationTest;
import com.trendvane.TestAuth;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@IntegrationTest
class SessionsTest {

    @Autowired MockMvc mvc;
    String email;

    record Device(String bearer, Cookie refresh, String id) {
    }

    @BeforeEach
    void register() throws Exception {
        email = "s-" + UUID.randomUUID() + "@example.com";
        mvc.perform(post("/api/v1/auth/register").with(r -> { r.setRemoteAddr("10.9." + (email.hashCode() & 0xff) + ".1"); return r; })
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"%s\",\"password\":\"test-password-123\",\"displayName\":\"S\"}".formatted(email)))
            .andExpect(status().isCreated());
    }

    Device signIn(String userAgent, String ip) throws Exception {
        MvcResult r = mvc.perform(post("/api/v1/auth/login").header("User-Agent", userAgent).with(x -> { x.setRemoteAddr(ip); return x; })
            .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"%s\",\"password\":\"test-password-123\"}".formatted(email)))
            .andExpect(status().isOk()).andReturn();
        String bearer = "Bearer " + JsonPath.read(r.getResponse().getContentAsString(), "$.accessToken");
        String sessions = mvc.perform(get("/api/v1/me/sessions").header("Authorization", bearer)).andReturn().getResponse().getContentAsString();
        List<String> current = JsonPath.read(sessions, "$[?(@.current == true)].id");
        return new Device(bearer, r.getResponse().getCookie(AuthController.COOKIE), current.getFirst());
    }

    int me(Device d) throws Exception {
        return mvc.perform(get("/api/v1/me").header("Authorization", d.bearer())).andReturn().getResponse().getStatus();
    }

    int refresh(Device d) throws Exception {
        return mvc.perform(post("/api/v1/auth/refresh").cookie(d.refresh())).andReturn().getResponse().getStatus();
    }

    @Test
    void listsEachSignInWithItsDeviceAndMarksThisOne() throws Exception {
        Device laptop = signIn("Mozilla/5.0 (Windows NT 10.0) Firefox/133.0", "10.1.1.1");
        Device phone = signIn("Mozilla/5.0 (iPhone) Safari/604.1", "10.2.2.2");
        String list = mvc.perform(get("/api/v1/me/sessions").header("Authorization", laptop.bearer()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2)).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(list, "$[?(@.current == true)].userAgent")).containsExactly("Mozilla/5.0 (Windows NT 10.0) Firefox/133.0");
        assertThat(JsonPath.<List<String>>read(list, "$[?(@.current == false)].ipAddress")).containsExactly("10.2.2.2");
        assertThat(JsonPath.<List<String>>read(list, "$[?(@.current == false)].id")).containsExactly(phone.id());
        // a refresh keeps the session (same id), it does not add one
        assertThat(refresh(phone)).isEqualTo(200);
        mvc.perform(get("/api/v1/me/sessions").header("Authorization", laptop.bearer())).andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void signingASessionOutStopsItAtOnce() throws Exception {
        Device laptop = signIn("Laptop", "10.1.1.1");
        Device phone = signIn("Phone", "10.2.2.2");
        assertThat(me(phone)).isEqualTo(200);
        mvc.perform(post("/api/v1/me/sessions/" + phone.id() + "/sign-out").header("Authorization", laptop.bearer()))
            .andExpect(status().isNoContent());
        assertThat(me(phone)).as("its access token is refused before it expires").isEqualTo(401);
        assertThat(refresh(phone)).as("and it cannot refresh").isEqualTo(401);
        assertThat(me(laptop)).isEqualTo(200);
        mvc.perform(post("/api/v1/me/sessions/" + phone.id() + "/sign-out").header("Authorization", laptop.bearer()))
            .andExpect(status().isNotFound());
        // another user's session cannot be touched
        String stranger = TestAuth.newUserBearer(mvc);
        mvc.perform(post("/api/v1/me/sessions/" + laptop.id() + "/sign-out").header("Authorization", stranger)).andExpect(status().isNotFound());
        assertThat(me(laptop)).isEqualTo(200);
    }

    @Test
    void signOutEverywhereElseKeepsThisDevice() throws Exception {
        Device laptop = signIn("Laptop", "10.1.1.1");
        Device phone = signIn("Phone", "10.2.2.2");
        Device tablet = signIn("Tablet", "10.3.3.3");
        mvc.perform(post("/api/v1/me/sessions/sign-out-others").header("Authorization", laptop.bearer()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.signedOut").value(2));
        assertThat(me(phone)).isEqualTo(401);
        assertThat(me(tablet)).isEqualTo(401);
        assertThat(refresh(tablet)).isEqualTo(401);
        assertThat(me(laptop)).isEqualTo(200);
        assertThat(refresh(laptop)).isEqualTo(200);
        mvc.perform(get("/api/v1/me/sessions").header("Authorization", laptop.bearer())).andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void logoutAndPasswordChangeAlsoTakeEffectAtOnce() throws Exception {
        Device laptop = signIn("Laptop", "10.1.1.1");
        Device phone = signIn("Phone", "10.2.2.2");
        mvc.perform(post("/api/v1/auth/logout").cookie(phone.refresh())).andExpect(status().isNoContent());
        assertThat(me(phone)).isEqualTo(401);

        Device tablet = signIn("Tablet", "10.3.3.3");
        String body = mvc.perform(post("/api/v1/me/password").header("Authorization", laptop.bearer()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"test-password-123\",\"newPassword\":\"another-password-456\"}"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(me(tablet)).isEqualTo(401);
        assertThat(me(laptop)).as("the old token of the device that changed it is signed out too").isEqualTo(401);
        assertThat(me(new Device("Bearer " + JsonPath.read(body, "$.accessToken"), null, null))).isEqualTo(200);
    }
}
