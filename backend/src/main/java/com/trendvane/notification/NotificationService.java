package com.trendvane.notification;

import com.trendvane.shared.ApiException;
import com.trendvane.shared.Paged;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class NotificationService {

    static final int PAGE_SIZE = 20;

    public record NotificationDto(UUID id, String kind, String title, String body, String link, Instant createdAt, Instant readAt) {
    }

    /** A page of notifications, newest first, plus the unread count for the bell. */
    public record Inbox(long total, int page, int size, long unread, List<NotificationDto> items) {
    }

    private final JdbcTemplate jdbc;

    NotificationService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Joins the caller's transaction, so a notification exists only if the event that caused it was saved. */
    public UUID notify(UUID userId, String kind, String title, String body, String link) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO notifications (id, user_id, kind, title, body, link) VALUES (?,?,?,?,?,?)",
            id, userId, kind, title, body, link);
        return id;
    }

    public Inbox inbox(UUID userId, int page) {
        long total = jdbc.queryForObject("SELECT count(*) FROM notifications WHERE user_id = ?", Long.class, userId);
        long unread = jdbc.queryForObject("SELECT count(*) FROM notifications WHERE user_id = ? AND read_at IS NULL", Long.class, userId);
        List<NotificationDto> items = jdbc.query(
            "SELECT * FROM notifications WHERE user_id = ? ORDER BY created_at DESC, id LIMIT ? OFFSET ?",
            (rs, i) -> new NotificationDto(rs.getObject("id", UUID.class), rs.getString("kind"), rs.getString("title"),
                rs.getString("body"), rs.getString("link"), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("read_at") == null ? null : rs.getTimestamp("read_at").toInstant()),
            userId, PAGE_SIZE, Paged.offset(page, PAGE_SIZE));
        return new Inbox(total, Math.max(page, 0), PAGE_SIZE, unread, items);
    }

    public void markRead(UUID userId, UUID id) {
        int n = jdbc.update("UPDATE notifications SET read_at = coalesce(read_at, now()) WHERE id = ? AND user_id = ?", id, userId);
        if (n == 0) throw ApiException.notFound("Notification");
    }

    public int markAllRead(UUID userId) {
        return jdbc.update("UPDATE notifications SET read_at = now() WHERE user_id = ? AND read_at IS NULL", userId);
    }
}
