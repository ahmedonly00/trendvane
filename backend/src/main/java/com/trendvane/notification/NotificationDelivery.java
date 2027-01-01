package com.trendvane.notification;

import com.trendvane.shared.TrendvaneProperties;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * Sends new notifications by email and browser push. Each run claims a batch by marking it delivered first, so
 * several instances never send the same notification twice (at most once: a crash mid-batch loses those messages,
 * which stay in the in-app inbox).
 */
@Service
class NotificationDelivery {

    private static final Logger log = LoggerFactory.getLogger(NotificationDelivery.class);
    static final int BATCH = 50;

    private final JdbcTemplate jdbc;
    private final JavaMailSender mail;
    private final PushClient push;
    private final TrendvaneProperties props;
    private final ObjectMapper json;

    NotificationDelivery(JdbcTemplate jdbc, JavaMailSender mail, PushClient push, TrendvaneProperties props, ObjectMapper json) {
        this.jdbc = jdbc;
        this.mail = mail;
        this.push = push;
        this.props = props;
        this.json = json;
    }

    /** Delivers up to one batch; returns how many notifications were claimed. */
    int deliverPending() {
        List<Map<String, Object>> batch = jdbc.queryForList("""
            UPDATE notifications SET delivered_at = now() WHERE id IN (
              SELECT id FROM notifications WHERE delivered_at IS NULL ORDER BY created_at LIMIT ? FOR UPDATE SKIP LOCKED)
            RETURNING id, user_id, title, body, link,
              created_at < now() - interval '30 minutes' AS stale""", BATCH);
        for (Map<String, Object> n : batch) {
            // claimed late (the jobs were down): in-app only, as a late email about a price would mislead
            if (Boolean.TRUE.equals(n.get("stale"))) continue;
            try {
                deliver(n);
            } catch (RuntimeException e) { // one bad notification must not stop the rest of the batch
                log.warn("Delivery of notification {} failed: {}", n.get("id"), e.toString());
            }
        }
        return batch.size();
    }

    private void deliver(Map<String, Object> n) {
        UUID userId = (UUID) n.get("user_id");
        String title = (String) n.get("title");
        String body = (String) n.get("body");
        String link = (String) n.get("link");
        Map<String, Object> to = jdbc.queryForMap("""
            SELECT u.email, coalesce(s.email_enabled, true) AS email_enabled
            FROM users u LEFT JOIN notification_settings s ON s.user_id = u.id WHERE u.id = ?""", userId);
        if (Boolean.TRUE.equals(to.get("email_enabled"))) email((String) to.get("email"), title, body, link);
        List<Map<String, Object>> subs = push.enabled()
            ? jdbc.queryForList("SELECT id, endpoint, p256dh, auth FROM push_subscriptions WHERE user_id = ?", userId) : List.of();
        if (subs.isEmpty()) return;
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("id", n.get("id").toString());
        msg.put("title", title);
        msg.put("body", body.length() > 1000 ? body.substring(0, 1000) + "…" : body);
        msg.put("link", link == null ? "/" : link);
        byte[] payload = json.writeValueAsBytes(msg);
        for (Map<String, Object> s : subs) {
            PushClient.Result r = push.send((String) s.get("endpoint"), (String) s.get("p256dh"), (String) s.get("auth"), payload);
            if (r == PushClient.Result.GONE) jdbc.update("DELETE FROM push_subscriptions WHERE id = ?", s.get("id"));
        }
    }

    private void email(String address, String title, String body, String link) {
        SimpleMailMessage m = new SimpleMailMessage();
        m.setFrom(props.mailFrom());
        m.setTo(address);
        m.setSubject("Trendvane: " + title);
        m.setText(body + "\n\n"
            + (link == null ? "" : "Open it: " + props.baseUrl() + link + "\n\n")
            + "You get these emails because email notifications are on. Turn them off in Settings: "
            + props.baseUrl() + "/settings\n");
        try {
            mail.send(m);
        } catch (MailException e) {
            log.warn("Notification email failed: {}", e.getMessage()); // no address in logs
        }
    }
}
