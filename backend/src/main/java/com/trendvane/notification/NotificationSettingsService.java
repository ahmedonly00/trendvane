package com.trendvane.notification;

import com.trendvane.shared.ApiException;
import com.trendvane.shared.RateLimiter;
import java.time.Duration;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Per-user delivery choices: email on or off, and the browsers that allowed push. */
@Service
class NotificationSettingsService {

    static final int MAX_DEVICES = 10;

    record NotificationSettings(boolean emailEnabled, boolean pushAvailable, String vapidPublicKey, int pushDevices) {
    }

    private final JdbcTemplate jdbc;
    private final PushClient push;
    private final NotificationService notifications;
    private final RateLimiter rateLimiter;

    NotificationSettingsService(JdbcTemplate jdbc, PushClient push, NotificationService notifications, RateLimiter rateLimiter) {
        this.jdbc = jdbc;
        this.push = push;
        this.notifications = notifications;
        this.rateLimiter = rateLimiter;
    }

    NotificationSettings get(UUID userId) {
        Boolean email = jdbc.query("SELECT email_enabled FROM notification_settings WHERE user_id = ?",
            (rs, i) -> rs.getBoolean(1), userId).stream().findFirst().orElse(true);
        Integer devices = jdbc.queryForObject("SELECT count(*) FROM push_subscriptions WHERE user_id = ?", Integer.class, userId);
        return new NotificationSettings(email, push.enabled(), push.publicKey(), devices);
    }

    NotificationSettings setEmail(UUID userId, boolean enabled) {
        jdbc.update("""
            INSERT INTO notification_settings (user_id, email_enabled) VALUES (?, ?)
            ON CONFLICT (user_id) DO UPDATE SET email_enabled = excluded.email_enabled, updated_at = now()""", userId, enabled);
        return get(userId);
    }

    /** Saves this browser's subscription; a browser that was another user's now belongs to this one. */
    @Transactional
    void subscribe(UUID userId, String endpoint, String p256dh, String auth) {
        if (!push.enabled()) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "PUSH_UNAVAILABLE", "Browser notifications are not set up on this server");
        if (!WebPush.allowedEndpoint(endpoint)) throw new ApiException(HttpStatus.BAD_REQUEST, "PUSH_ENDPOINT_REJECTED", "This browser's push service is not supported");
        try {
            WebPush.publicKey(WebPush.b64(p256dh));
            if (WebPush.b64(auth).length != 16) throw new IllegalArgumentException();
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "PUSH_KEYS_INVALID", "The browser sent invalid push keys");
        }
        jdbc.update("""
            INSERT INTO push_subscriptions (id, user_id, endpoint, p256dh, auth) VALUES (?, ?, ?, ?, ?)
            ON CONFLICT (endpoint) DO UPDATE SET user_id = excluded.user_id, p256dh = excluded.p256dh, auth = excluded.auth, created_at = now()""",
            UUID.randomUUID(), userId, endpoint, p256dh, auth);
        jdbc.update("""
            DELETE FROM push_subscriptions WHERE user_id = ? AND id NOT IN (
              SELECT id FROM push_subscriptions WHERE user_id = ? ORDER BY created_at DESC LIMIT ?)""", userId, userId, MAX_DEVICES);
    }

    void unsubscribe(UUID userId, String endpoint) {
        jdbc.update("DELETE FROM push_subscriptions WHERE user_id = ? AND endpoint = ?", userId, endpoint);
    }

    UUID sendTest(UUID userId) {
        rateLimiter.check("notify-test:" + userId, 5, Duration.ofHours(1)); // each one may send an email
        return notifications.notify(userId, "TEST", "Test notification", "Notifications are working.", "/settings");
    }
}
