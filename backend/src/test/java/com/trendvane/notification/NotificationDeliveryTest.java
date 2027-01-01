package com.trendvane.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.trendvane.IntegrationTest;
import com.trendvane.TestAuth;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@IntegrationTest
class NotificationDeliveryTest {

    static final String ENDPOINT = "https://fcm.googleapis.com/fcm/send/" + UUID.randomUUID();
    static final String P256DH = WebPushTest.UA_PUBLIC;
    static final String AUTH = WebPushTest.AUTH;

    @Autowired MockMvc mvc;
    @Autowired NotificationDelivery delivery;
    @Autowired NotificationService notifications;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean JavaMailSender mail;
    @MockitoBean PushClient push;
    String auth;
    String email;
    UUID userId;

    @BeforeEach
    void setUp() throws Exception {
        when(push.enabled()).thenReturn(true);
        when(push.publicKey()).thenReturn(WebPushTest.AS_PUBLIC);
        when(push.send(anyString(), anyString(), anyString(), any())).thenReturn(PushClient.Result.SENT);
        auth = TestAuth.newUserBearer(mvc);
        String me = mvc.perform(get("/api/v1/me").header("Authorization", auth)).andReturn().getResponse().getContentAsString();
        email = JsonPath.read(me, "$.email");
        userId = UUID.fromString(JsonPath.read(me, "$.id"));
    }

    ResultActions subscribe(String user, String endpoint, String p256dh, String authSecret) throws Exception {
        return mvc.perform(post("/api/v1/notifications/push-subscriptions").header("Authorization", user)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"endpoint\":\"%s\",\"keys\":{\"p256dh\":\"%s\",\"auth\":\"%s\"}}".formatted(endpoint, p256dh, authSecret)));
    }

    void drain() {
        while (delivery.deliverPending() > 0) {
            // other tests' notifications may be waiting too
        }
    }

    List<SimpleMailMessage> mailsTo(String address) {
        ArgumentCaptor<SimpleMailMessage> c = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail, atLeast(0)).send(c.capture());
        return c.getAllValues().stream().filter(m -> List.of(m.getTo()).contains(address)).toList();
    }

    @Test
    void emailAndPushForANewNotificationOnceEach() throws Exception {
        mvc.perform(get("/api/v1/notifications/settings").header("Authorization", auth)).andExpect(status().isOk())
            .andExpect(jsonPath("$.emailEnabled").value(true)).andExpect(jsonPath("$.pushAvailable").value(true))
            .andExpect(jsonPath("$.vapidPublicKey").value(WebPushTest.AS_PUBLIC)).andExpect(jsonPath("$.pushDevices").value(0));
        subscribe(auth, ENDPOINT, P256DH, AUTH).andExpect(status().isNoContent());
        subscribe(auth, ENDPOINT, P256DH, AUTH).andExpect(status().isNoContent()); // same browser again: still one device
        mvc.perform(get("/api/v1/notifications/settings").header("Authorization", auth)).andExpect(jsonPath("$.pushDevices").value(1));

        mvc.perform(post("/api/v1/notifications/test").header("Authorization", auth)).andExpect(status().isAccepted());
        drain();
        drain(); // delivered once only

        List<SimpleMailMessage> sent = mailsTo(email);
        assertThat(sent).hasSize(1);
        assertThat(sent.getFirst().getSubject()).isEqualTo("Trendvane: Test notification");
        assertThat(sent.getFirst().getText()).contains("Notifications are working.").contains("/settings");
        ArgumentCaptor<byte[]> payload = ArgumentCaptor.forClass(byte[].class);
        verify(push).send(eq(ENDPOINT), eq(P256DH), eq(AUTH), payload.capture());
        String json = new String(payload.getValue(), StandardCharsets.UTF_8);
        assertThat(json).contains("\"title\":\"Test notification\"").contains("\"link\":\"/settings\"");
        // still in the in-app inbox
        mvc.perform(get("/api/v1/notifications").header("Authorization", auth)).andExpect(jsonPath("$.items[0].title").value("Test notification"));
    }

    @Test
    void emailOffMeansNoEmailAndGoneSubscriptionsAreRemoved() throws Exception {
        mvc.perform(put("/api/v1/notifications/settings").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
            .content("{\"emailEnabled\":false}")).andExpect(status().isOk()).andExpect(jsonPath("$.emailEnabled").value(false));
        String endpoint = ENDPOINT + "-gone";
        subscribe(auth, endpoint, P256DH, AUTH).andExpect(status().isNoContent());
        when(push.send(eq(endpoint), anyString(), anyString(), any())).thenReturn(PushClient.Result.GONE);

        notifications.notify(userId, "TEST", "Hello", "Body", null);
        drain();

        assertThat(mailsTo(email)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM push_subscriptions WHERE user_id = ?", Integer.class, userId)).isZero();
    }

    @Test
    void lateNotificationsStayInAppOnly() throws Exception {
        jdbc.update("INSERT INTO notifications (id, user_id, kind, title, body, created_at) VALUES (?,?,'TEST','Old','Body', now() - interval '2 hours')",
            UUID.randomUUID(), userId);
        drain();
        assertThat(mailsTo(email)).isEmpty();
        verify(push, never()).send(anyString(), anyString(), anyString(), any());
    }

    @Test
    void aBrowserMovesToWhoeverSignsInOnIt() throws Exception {
        String endpoint = ENDPOINT + "-shared";
        subscribe(auth, endpoint, P256DH, AUTH).andExpect(status().isNoContent());
        String other = TestAuth.newUserBearer(mvc);
        subscribe(other, endpoint, P256DH, AUTH).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/notifications/settings").header("Authorization", auth)).andExpect(jsonPath("$.pushDevices").value(0));
        mvc.perform(get("/api/v1/notifications/settings").header("Authorization", other)).andExpect(jsonPath("$.pushDevices").value(1));
        // removing it is scoped to the caller
        mvc.perform(post("/api/v1/notifications/push-subscriptions/remove").header("Authorization", auth)
            .contentType(MediaType.APPLICATION_JSON).content("{\"endpoint\":\"" + endpoint + "\"}")).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/notifications/settings").header("Authorization", other)).andExpect(jsonPath("$.pushDevices").value(1));
        mvc.perform(post("/api/v1/notifications/push-subscriptions/remove").header("Authorization", other)
            .contentType(MediaType.APPLICATION_JSON).content("{\"endpoint\":\"" + endpoint + "\"}")).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/notifications/settings").header("Authorization", other)).andExpect(jsonPath("$.pushDevices").value(0));
    }

    @Test
    void refusesOtherServersBadKeysAndPushWhenOff() throws Exception {
        subscribe(auth, "https://169.254.169.254/latest/meta-data", P256DH, AUTH).andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("PUSH_ENDPOINT_REJECTED"));
        subscribe(auth, ENDPOINT + "-x", "BAAA", AUTH).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("PUSH_KEYS_INVALID"));
        subscribe(auth, ENDPOINT + "-x", P256DH, "c2hvcnQ").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("PUSH_KEYS_INVALID"));
        mvc.perform(put("/api/v1/notifications/settings").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
            .content("{}")).andExpect(status().isBadRequest());
        when(push.enabled()).thenReturn(false);
        subscribe(auth, ENDPOINT + "-x", P256DH, AUTH).andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.code").value("PUSH_UNAVAILABLE"));
        mvc.perform(post("/api/v1/notifications/test")).andExpect(status().isUnauthorized());
    }

    @Test
    void testNotificationsAreRateLimited() throws Exception {
        for (int i = 0; i < 5; i++) mvc.perform(post("/api/v1/notifications/test").header("Authorization", auth)).andExpect(status().isAccepted());
        mvc.perform(post("/api/v1/notifications/test").header("Authorization", auth)).andExpect(status().isTooManyRequests());
    }
}
