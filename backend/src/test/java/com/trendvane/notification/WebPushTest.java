package com.trendvane.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPublicKey;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class WebPushTest {

    // RFC 8291 Appendix A (whitespace removed): the RFC's published example keys, not credentials of this project
    static final String AS_PUBLIC = "BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8"; // ggignore
    static final String AS_PRIVATE = "yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw"; // ggignore
    static final String UA_PUBLIC = "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4"; // ggignore
    static final String SALT = "DGv6ra1nlYgDCS1FRnbzlw"; // ggignore
    static final String AUTH = "BTBZMqHH6r4Tts7J_aSIgg"; // ggignore
    static final String PLAINTEXT = "V2hlbiBJIGdyb3cgdXAsIEkgd2FudCB0byBiZSBhIHdhdGVybWVsb24"; // ggignore
    static final String HEADER = "DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8"; // ggignore
    static final String CIPHERTEXT = "8pfeW0KbunFT06SuDKoJH9Ql87S1QUrdirN6GcG7sFz1y1sqLgVi1VhjVkHsUoEsbI_0LpXMuGvnzQ"; // ggignore

    @Test
    void matchesTheRfc8291Example() {
        KeyPair as = new KeyPair(WebPush.publicKey(WebPush.b64(AS_PUBLIC)), WebPush.privateKey(WebPush.b64(AS_PRIVATE)));
        byte[] out = WebPush.encrypt(WebPush.b64(PLAINTEXT), WebPush.b64(UA_PUBLIC), WebPush.b64(AUTH), as, WebPush.b64(SALT));
        assertThat(WebPush.b64(Arrays.copyOf(out, 86))).isEqualTo(HEADER);
        assertThat(WebPush.b64(Arrays.copyOfRange(out, 86, out.length))).isEqualTo(CIPHERTEXT);
    }

    @Test
    void freshKeysAndSaltEachTime() {
        byte[] a = WebPush.encrypt("hi".getBytes(StandardCharsets.UTF_8), WebPush.b64(UA_PUBLIC), WebPush.b64(AUTH));
        byte[] b = WebPush.encrypt("hi".getBytes(StandardCharsets.UTF_8), WebPush.b64(UA_PUBLIC), WebPush.b64(AUTH));
        assertThat(Arrays.copyOf(a, 16)).isNotEqualTo(Arrays.copyOf(b, 16));
        assertThat(a).hasSize(86 + 2 + 1 + 16);
    }

    @Test
    void refusesPointsOffTheCurveAndBadSizes() {
        byte[] p = WebPush.b64(UA_PUBLIC);
        p[64] ^= 1;
        assertThatThrownBy(() -> WebPush.publicKey(p)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WebPush.publicKey(new byte[33])).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WebPush.encrypt(new byte[1], WebPush.b64(UA_PUBLIC), new byte[8])).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void vapidTokenVerifiesWithThePublicKey() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(WebPush.P256);
        KeyPair kp = g.generateKeyPair();
        String jwt = WebPush.vapidJwt("https://fcm.googleapis.com", "mailto:ops@example.com", 2_000_000_000L,
            (java.security.interfaces.ECPrivateKey) kp.getPrivate());
        String[] parts = jwt.split("\\.");
        assertThat(new String(WebPush.b64(parts[1]), StandardCharsets.UTF_8))
            .isEqualTo("{\"aud\":\"https://fcm.googleapis.com\",\"exp\":2000000000,\"sub\":\"mailto:ops@example.com\"}");
        assertThat(WebPush.b64(parts[2])).hasSize(64); // raw r||s
        assertThat(WebPush.verify((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII), WebPush.b64(parts[2]),
            (ECPublicKey) kp.getPublic())).isTrue();
        assertThat(WebPush.raw((ECPublicKey) kp.getPublic())).hasSize(65);
    }

    @Test
    void onlyBrowserPushServicesAreAllowed() {
        assertThat(WebPush.allowedEndpoint("https://fcm.googleapis.com/fcm/send/abc")).isTrue();
        assertThat(WebPush.allowedEndpoint("https://updates.push.services.mozilla.com/wpush/v2/abc")).isTrue();
        assertThat(WebPush.allowedEndpoint("https://wns2-db5p.notify.windows.com/w/?token=abc")).isTrue();
        assertThat(WebPush.allowedEndpoint("https://web.push.apple.com/abc")).isTrue();
        assertThat(WebPush.allowedEndpoint("http://fcm.googleapis.com/fcm/send/abc")).isFalse();        // not https
        assertThat(WebPush.allowedEndpoint("https://fcm.googleapis.com:8443/x")).isFalse();
        assertThat(WebPush.allowedEndpoint("https://user@fcm.googleapis.com/x")).isFalse();
        assertThat(WebPush.allowedEndpoint("https://evil.com/notify.windows.com")).isFalse();
        assertThat(WebPush.allowedEndpoint("https://notify.windows.com.evil.com/x")).isFalse();
        assertThat(WebPush.allowedEndpoint("https://169.254.169.254/latest")).isFalse();
        assertThat(WebPush.allowedEndpoint("https://localhost/x")).isFalse();
        assertThat(WebPush.allowedEndpoint("not a url")).isFalse();
        assertThat(WebPush.allowedEndpoint(null)).isFalse();
    }

    @Test
    void pushClientRefusesKeysThatAreNotAPair() {
        assertThatThrownBy(() -> new PushClient(UA_PUBLIC, AS_PRIVATE, "", "a@b.c"))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("not a key pair");
        PushClient ok = new PushClient(AS_PUBLIC, AS_PRIVATE, "", "a@b.c");
        assertThat(ok.enabled()).isTrue();
        assertThat(ok.publicKey()).isEqualTo(AS_PUBLIC);
        assertThat(new PushClient("", "", "", "a@b.c").enabled()).isFalse();
    }
}
