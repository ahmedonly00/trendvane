package com.trendvane.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.trendvane.IntegrationTest;
import jakarta.servlet.http.Cookie;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@IntegrationTest
class AuthFlowTest {

    @Autowired MockMvc mvc;
    @Autowired StringRedisTemplate redis;
    @MockitoBean JavaMailSender mailSender;

    @BeforeEach
    void clearRateLimits() {
        var keys = redis.keys("rl:*");
        if (keys != null && !keys.isEmpty()) redis.delete(keys);
    }

    private String email() {
        return "user-" + UUID.randomUUID() + "@example.com";
    }

    private void register(String email, String password) throws Exception {
        mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"%s\",\"password\":\"%s\",\"displayName\":\"Test\"}".formatted(email, password)))
            .andExpect(status().isCreated());
    }

    private MvcResult login(String email, String password) throws Exception {
        return mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password)))
            .andReturn();
    }

    private static Cookie refreshCookie(MvcResult r) {
        return r.getResponse().getCookie(AuthController.COOKIE);
    }

    @Test
    void registerLoginMeRefreshLogout() throws Exception {
        String email = email();
        register(email.toUpperCase(), "correct-horse-battery");

        MvcResult res = login(email, "correct-horse-battery");
        assertThat(res.getResponse().getStatus()).isEqualTo(200);
        String access = JsonPath.read(res.getResponse().getContentAsString(), "$.accessToken");
        Cookie rt = refreshCookie(res);
        assertThat(rt.isHttpOnly()).isTrue();
        assertThat(res.getResponse().getHeader("Set-Cookie")).contains("SameSite=Strict").contains("Path=/api/v1/auth");

        mvc.perform(get("/api/v1/me").header("Authorization", "Bearer " + access))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.email").value(email))
            .andExpect(jsonPath("$.role").value("USER"));

        MvcResult refreshed = mvc.perform(post("/api/v1/auth/refresh").cookie(rt)).andExpect(status().isOk()).andReturn();
        Cookie rt2 = refreshCookie(refreshed);
        assertThat(rt2.getValue()).isNotEqualTo(rt.getValue());

        mvc.perform(post("/api/v1/auth/logout").cookie(rt2)).andExpect(status().isNoContent());
        mvc.perform(post("/api/v1/auth/refresh").cookie(rt2)).andExpect(status().isUnauthorized());
    }

    @Test
    void reusingARotatedRefreshTokenRevokesTheFamily() throws Exception {
        String email = email();
        register(email, "correct-horse-battery");
        Cookie original = refreshCookie(login(email, "correct-horse-battery"));
        Cookie rotated = refreshCookie(mvc.perform(post("/api/v1/auth/refresh").cookie(original)).andReturn());

        mvc.perform(post("/api/v1/auth/refresh").cookie(original))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("INVALID_REFRESH_TOKEN"));
        // the legitimate-looking newer token is now revoked too
        mvc.perform(post("/api/v1/auth/refresh").cookie(rotated)).andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsDuplicateEmailBadInputAndWrongPassword() throws Exception {
        String email = email();
        register(email, "correct-horse-battery");
        mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"%s\",\"password\":\"another-password\",\"displayName\":\"X\"}".formatted(email)))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("EMAIL_TAKEN"));
        mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"not-an-email\",\"password\":\"short\",\"displayName\":\"\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
            .andExpect(jsonPath("$.details.fields.password").exists())
            .andExpect(header().exists("X-Trace-Id"));
        assertThat(login(email, "wrong-password-123").getResponse().getStatus()).isEqualTo(401);
        assertThat(login(email(), "whatever-password").getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void loginIsRateLimitedPerEmail() throws Exception {
        String email = email();
        register(email, "correct-horse-battery");
        for (int i = 0; i < 5; i++) login(email, "wrong-password-123");
        MvcResult sixth = login(email, "correct-horse-battery");
        assertThat(sixth.getResponse().getStatus()).isEqualTo(429);
    }

    @Test
    void protectedEndpointsRequireAuthWithApiErrorShape() throws Exception {
        mvc.perform(get("/api/v1/me")).andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mvc.perform(get("/api/v1/me").header("Authorization", "Bearer not.a.jwt"))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void passwordResetFlowRevokesSessions() throws Exception {
        String email = email();
        register(email, "correct-horse-battery");
        Cookie session = refreshCookie(login(email, "correct-horse-battery"));

        mvc.perform(post("/api/v1/auth/password/forgot").contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"%s\"}".formatted(email))).andExpect(status().isAccepted());
        mvc.perform(post("/api/v1/auth/password/forgot").contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"%s\"}".formatted(email()))).andExpect(status().isAccepted()); // unknown: same answer

        ArgumentCaptor<SimpleMailMessage> sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(sent.capture());
        Matcher m = Pattern.compile("token=([A-Za-z0-9_-]+)").matcher(sent.getValue().getText());
        assertThat(m.find()).isTrue();
        String token = m.group(1);

        String body = "{\"token\":\"%s\",\"newPassword\":\"brand-new-password\"}".formatted(token);
        mvc.perform(post("/api/v1/auth/password/reset").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isNoContent());
        mvc.perform(post("/api/v1/auth/password/reset").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_TOKEN"));

        mvc.perform(post("/api/v1/auth/refresh").cookie(session)).andExpect(status().isUnauthorized());
        assertThat(login(email, "correct-horse-battery").getResponse().getStatus()).isEqualTo(401);
        assertThat(login(email, "brand-new-password").getResponse().getStatus()).isEqualTo(200);
    }

    private org.springframework.test.web.servlet.ResultActions changePassword(String access, String current, String next) throws Exception {
        return mvc.perform(post("/api/v1/auth/password/change").contentType(MediaType.APPLICATION_JSON)
            .header("Authorization", access == null ? "" : "Bearer " + access)
            .content("{\"currentPassword\":\"%s\",\"newPassword\":\"%s\"}".formatted(current, next)));
    }

    @Test
    void changePasswordChecksTheCurrentOneAndKeepsOnlyThisSessionSignedIn() throws Exception {
        String email = email();
        register(email, "correct-horse-battery");
        Cookie otherDevice = refreshCookie(login(email, "correct-horse-battery"));
        MvcResult here = login(email, "correct-horse-battery");
        String access = JsonPath.read(here.getResponse().getContentAsString(), "$.accessToken");

        mvc.perform(post("/api/v1/auth/password/change").contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"correct-horse-battery\",\"newPassword\":\"new-horse-battery\"}"))
            .andExpect(status().isUnauthorized());
        changePassword(access, "wrong-password-123", "new-horse-battery")
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_CURRENT_PASSWORD"));
        changePassword(access, "correct-horse-battery", "correct-horse-battery")
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("PASSWORD_UNCHANGED"));
        changePassword(access, "correct-horse-battery", "short")
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        MvcResult changed = changePassword(access, "correct-horse-battery", "new-horse-battery")
            .andExpect(status().isOk()).andExpect(jsonPath("$.accessToken").isNotEmpty()).andReturn();
        Cookie fresh = refreshCookie(changed);
        assertThat(fresh.getValue()).isNotBlank();
        mvc.perform(post("/api/v1/auth/refresh").cookie(otherDevice)).andExpect(status().isUnauthorized()); // other devices signed out
        mvc.perform(post("/api/v1/auth/refresh").cookie(fresh)).andExpect(status().isOk());                // this one stays in
        assertThat(login(email, "correct-horse-battery").getResponse().getStatus()).isEqualTo(401);
        assertThat(login(email, "new-horse-battery").getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void changePasswordIsRateLimitedPerUser() throws Exception {
        String email = email();
        register(email, "correct-horse-battery");
        String access = JsonPath.read(login(email, "correct-horse-battery").getResponse().getContentAsString(), "$.accessToken");
        for (int i = 0; i < 5; i++) changePassword(access, "wrong-password-" + i, "new-horse-battery").andExpect(status().isBadRequest());
        changePassword(access, "correct-horse-battery", "new-horse-battery").andExpect(status().isTooManyRequests());
    }

    @Test
    void adminEmailGetsAdminRoleAndProfileUpdates() throws Exception {
        clearRateLimits();
        String email = "admin@example.com";
        if (login(email, "admin-password-123").getResponse().getStatus() != 200) register(email, "admin-password-123");
        String access = JsonPath.read(login(email, "admin-password-123").getResponse().getContentAsString(), "$.accessToken");
        mvc.perform(get("/api/v1/me").header("Authorization", "Bearer " + access)).andExpect(jsonPath("$.role").value("ADMIN"));
        mvc.perform(patch("/api/v1/me").header("Authorization", "Bearer " + access).contentType(MediaType.APPLICATION_JSON)
                .content("{\"timezone\":\"Africa/Kigali\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.timezone").value("Africa/Kigali"));
        mvc.perform(patch("/api/v1/me").header("Authorization", "Bearer " + access).contentType(MediaType.APPLICATION_JSON)
                .content("{\"timezone\":\"Mars/Base\"}"))
            .andExpect(status().isBadRequest());
    }
}
