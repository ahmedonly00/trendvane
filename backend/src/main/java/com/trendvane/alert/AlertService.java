package com.trendvane.alert;

import com.trendvane.audit.AuditService;
import com.trendvane.instrument.Instrument;
import com.trendvane.instrument.InstrumentService;
import com.trendvane.marketdata.MarketDataService;
import com.trendvane.marketdata.MarketHours;
import com.trendvane.marketdata.Quote;
import com.trendvane.notification.NotificationService;
import com.trendvane.shared.ApiException;
import com.trendvane.shared.Paged;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class AlertService {

    static final int MAX_ACTIVE = 50;
    static final int PAGE_SIZE = 20;
    static final Duration MAX_QUOTE_AGE = Duration.ofMinutes(2); // same limit that labels a quote LIVE
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM HH:mm 'UTC'", Locale.ENGLISH).withZone(ZoneOffset.UTC);
    private static final Logger log = LoggerFactory.getLogger(AlertService.class);

    public record AlertDto(UUID id, String symbol, String direction, String price, String note, String status, Instant createdAt,
                           Instant triggeredAt, String triggeredPrice) {
    }

    private final JdbcTemplate jdbc;
    private final InstrumentService instruments;
    private final MarketDataService market;
    private final MarketHours hours;
    private final NotificationService notifications;
    private final TransactionTemplate tx;
    private final AuditService audit;

    AlertService(JdbcTemplate jdbc, InstrumentService instruments, MarketDataService market, MarketHours hours,
                 NotificationService notifications, TransactionTemplate tx, AuditService audit) {
        this.jdbc = jdbc;
        this.instruments = instruments;
        this.market = market;
        this.hours = hours;
        this.notifications = notifications;
        this.tx = tx;
        this.audit = audit;
    }

    public AlertDto create(UUID userId, String symbol, String direction, BigDecimal price, String note) {
        Instrument inst = instruments.require(symbol);
        String dir = direction == null ? "" : direction.toUpperCase(Locale.ROOT);
        if (!dir.equals("ABOVE") && !dir.equals("BELOW")) throw invalid("direction must be ABOVE or BELOW");
        if (price == null || price.signum() <= 0) throw invalid("price must be above 0");
        String n = note == null || note.isBlank() ? null : note.trim();
        if (n != null && n.length() > 140) throw invalid("note: at most 140 characters");
        Integer active = jdbc.queryForObject("SELECT count(*) FROM price_alerts WHERE user_id = ? AND status = 'ACTIVE'", Integer.class, userId);
        if (active >= MAX_ACTIVE) {
            throw new ApiException(HttpStatus.CONFLICT, "TOO_MANY_ALERTS", "You have " + MAX_ACTIVE + " active alerts; cancel one first.");
        }
        Optional<BigDecimal> mid = freshMid(inst);
        if (mid.isPresent() && met(dir, price, mid.get())) { // most likely a typo: it would fire at once
            throw new ApiException(HttpStatus.BAD_REQUEST, "ALERT_ALREADY_MET", "%s is already %s %s (now %s).".formatted(
                inst.symbol(), dir.equals("ABOVE") ? "at or above" : "at or below", px(price, inst), px(mid.get(), inst)));
        }
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO price_alerts (id, user_id, symbol, direction, price, note) VALUES (?,?,?,?,?,?)",
            id, userId, inst.symbol(), dir, price, n);
        audit.record(userId, "ALERT_CREATED", "price_alert", id, Map.of("symbol", inst.symbol(), "direction", dir, "price", price));
        return get(userId, id);
    }

    /** status ACTIVE, or HISTORY for triggered and cancelled ones. */
    public Paged<AlertDto> list(UUID userId, String status, int page) {
        String where = "HISTORY".equalsIgnoreCase(status) ? "status <> 'ACTIVE'" : "status = 'ACTIVE'";
        long total = jdbc.queryForObject("SELECT count(*) FROM price_alerts WHERE user_id = ? AND " + where, Long.class, userId);
        return new Paged<>(total, Math.max(page, 0), PAGE_SIZE, jdbc.query(
            "SELECT * FROM price_alerts WHERE user_id = ? AND " + where + " ORDER BY coalesce(triggered_at, created_at) DESC, id LIMIT ? OFFSET ?",
            (rs, i) -> dto(rs), userId, PAGE_SIZE, Paged.offset(page, PAGE_SIZE)));
    }

    public AlertDto cancel(UUID userId, UUID id) {
        AlertDto a = get(userId, id);
        if (jdbc.update("UPDATE price_alerts SET status = 'CANCELLED' WHERE id = ? AND user_id = ? AND status = 'ACTIVE'", id, userId) == 0) {
            throw new ApiException(HttpStatus.CONFLICT, "ALERT_NOT_ACTIVE", "This alert already " + a.status().toLowerCase(Locale.ROOT) + ".");
        }
        audit.record(userId, "ALERT_CANCELLED", "price_alert", id, Map.of());
        return get(userId, id);
    }

    /**
     * Fires every active alert whose level the fresh mid price has reached. Closed markets and stale or missing quotes
     * are skipped, never guessed. The conditional UPDATE fires each alert once, even with several job instances.
     */
    public int evaluate() {
        int fired = 0;
        for (String symbol : jdbc.queryForList("SELECT DISTINCT symbol FROM price_alerts WHERE status = 'ACTIVE'", String.class)) {
            Instrument inst = instruments.require(symbol);
            if (!hours.isOpen(inst)) continue;
            Optional<BigDecimal> mid;
            try {
                mid = freshMid(inst);
            } catch (RuntimeException e) {
                log.warn("Alert check skipped for {}: {}", symbol, e.getMessage());
                continue;
            }
            if (mid.isEmpty()) continue;
            BigDecimal m = mid.get();
            List<Map<String, Object>> hits = jdbc.queryForList("""
                SELECT id, user_id, direction, price, note FROM price_alerts WHERE symbol = ? AND status = 'ACTIVE'
                  AND ((direction = 'ABOVE' AND price <= ?) OR (direction = 'BELOW' AND price >= ?))""", symbol, m, m);
            for (Map<String, Object> h : hits) {
                Boolean ok = tx.execute(s -> {
                    UUID id = (UUID) h.get("id");
                    if (jdbc.update("UPDATE price_alerts SET status = 'TRIGGERED', triggered_at = now(), triggered_price = ? WHERE id = ? AND status = 'ACTIVE'",
                        m, id) == 0) return false;
                    String dir = (String) h.get("direction");
                    String body = "Price " + px(m, inst) + " at " + WHEN.format(Instant.now()) + "."
                        + (h.get("note") == null ? "" : " Your note: " + h.get("note"));
                    notifications.notify((UUID) h.get("user_id"), "PRICE_ALERT",
                        symbol + (dir.equals("ABOVE") ? " rose to " : " fell to ") + px((BigDecimal) h.get("price"), inst), body,
                        "/markets/" + symbol);
                    return true;
                });
                if (Boolean.TRUE.equals(ok)) fired++;
            }
        }
        return fired;
    }

    private Optional<BigDecimal> freshMid(Instrument inst) {
        return market.quote(inst.symbol()).filter(q -> q.isFresh(MAX_QUOTE_AGE, Instant.now())).map(Quote::mid);
    }

    static boolean met(String dir, BigDecimal level, BigDecimal mid) {
        return dir.equals("ABOVE") ? mid.compareTo(level) >= 0 : mid.compareTo(level) <= 0;
    }

    private AlertDto get(UUID userId, UUID id) {
        return jdbc.query("SELECT * FROM price_alerts WHERE id = ? AND user_id = ?", (rs, i) -> dto(rs), id, userId)
            .stream().findFirst().orElseThrow(() -> ApiException.notFound("Alert"));
    }

    private AlertDto dto(ResultSet rs) throws SQLException {
        Instrument inst = instruments.require(rs.getString("symbol"));
        BigDecimal tp = rs.getBigDecimal("triggered_price");
        return new AlertDto(rs.getObject("id", UUID.class), inst.symbol(), rs.getString("direction"), px(rs.getBigDecimal("price"), inst),
            rs.getString("note"), rs.getString("status"), rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("triggered_at") == null ? null : rs.getTimestamp("triggered_at").toInstant(), tp == null ? null : px(tp, inst));
    }

    private static String px(BigDecimal v, Instrument inst) {
        return v.setScale(inst.pricePrecision(), RoundingMode.HALF_UP).toPlainString();
    }

    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", message);
    }
}
