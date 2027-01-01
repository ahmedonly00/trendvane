package com.trendvane.notification;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.time.Instant;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Sends encrypted Web Push messages with VAPID. Off (no error) unless VAPID_PUBLIC_KEY and VAPID_PRIVATE_KEY are set;
 * a key pair that does not belong together stops the application at startup.
 */
@Component
class PushClient {

    enum Result { SENT, GONE, FAILED }

    private static final Logger log = LoggerFactory.getLogger(PushClient.class);

    private final String publicKey;
    private final ECPrivateKey privateKey;
    private final String subject;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
        .followRedirects(HttpClient.Redirect.NEVER).build();

    PushClient(@Value("${trendvane.push.vapid-public-key:}") String publicKey,
               @Value("${trendvane.push.vapid-private-key:}") String privateKey,
               @Value("${trendvane.push.subject:}") String subject,
               @Value("${trendvane.mail-from:}") String mailFrom) {
        this.subject = !subject.isBlank() ? subject : "mailto:" + mailFrom;
        if (publicKey.isBlank() || privateKey.isBlank()) {
            this.publicKey = null;
            this.privateKey = null;
            return;
        }
        ECPublicKey pub = WebPush.publicKey(WebPush.b64(publicKey));
        ECPrivateKey priv = WebPush.privateKey(WebPush.b64(privateKey));
        byte[] probe = "vapid key check".getBytes(StandardCharsets.US_ASCII);
        if (!WebPush.verify(probe, WebPush.sign(probe, priv), pub)) {
            throw new IllegalStateException("VAPID_PUBLIC_KEY and VAPID_PRIVATE_KEY are not a key pair");
        }
        this.publicKey = WebPush.b64(WebPush.raw(pub));
        this.privateKey = priv;
    }

    boolean enabled() {
        return privateKey != null;
    }

    /** The key browsers subscribe with (applicationServerKey); null when push is off. */
    String publicKey() {
        return publicKey;
    }

    Result send(String endpoint, String p256dh, String auth, byte[] payload) {
        if (!enabled() || !WebPush.allowedEndpoint(endpoint)) return Result.FAILED;
        try {
            byte[] body = WebPush.encrypt(payload, WebPush.b64(p256dh), WebPush.b64(auth));
            String jwt = WebPush.vapidJwt(WebPush.origin(endpoint), subject, Instant.now().getEpochSecond() + 12 * 3600, privateKey);
            HttpRequest req = HttpRequest.newBuilder(URI.create(endpoint)).timeout(Duration.ofSeconds(10))
                .header("TTL", "86400").header("Urgency", "normal")
                .header("Content-Encoding", "aes128gcm").header("Content-Type", "application/octet-stream")
                .header("Authorization", "vapid t=" + jwt + ", k=" + publicKey)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
            int status = http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status == 404 || status == 410) return Result.GONE; // the browser unsubscribed or the subscription expired
            if (status / 100 == 2) return Result.SENT;
            log.warn("Push service {} answered HTTP {}", WebPush.origin(endpoint), status);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.warn("Push to {} failed: {}", WebPush.origin(endpoint), e.toString());
        }
        return Result.FAILED;
    }
}
