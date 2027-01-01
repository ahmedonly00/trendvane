package com.trendvane.marketdata;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes stored candles older than their timeframe's retention, so short timeframes do not grow the table forever.
 * Each window keeps more than the 5000 bars a backtest can ask for, weekends included; older bars are fetched from
 * the provider again if anyone needs them. H4, D1 and W1 are small and kept.
 */
@Component
class CandleRetention {

    static final Map<Timeframe, Duration> KEEP = Map.of(
        Timeframe.M1, Duration.ofDays(7),     // 5000 bars = 3.5 days (4.9 with a weekend)
        Timeframe.M5, Duration.ofDays(30),    // 17 days (24)
        Timeframe.M15, Duration.ofDays(90),   // 52 days (73)
        Timeframe.M30, Duration.ofDays(180),  // 104 days (146)
        Timeframe.H1, Duration.ofDays(400));  // 208 days (292)
    private static final int BATCH = 5000; // short deletes: no long lock on a busy table
    private static final Logger log = LoggerFactory.getLogger(CandleRetention.class);

    private final JdbcTemplate jdbc;
    private final boolean enabled;

    CandleRetention(JdbcTemplate jdbc, @Value("${trendvane.market.retention-enabled:true}") boolean enabled) {
        this.jdbc = jdbc;
        this.enabled = enabled;
    }

    @Scheduled(cron = "0 30 3 * * *", zone = "UTC")
    void nightly() {
        if (enabled) purge(Instant.now());
    }

    /** Returns how many candles were deleted. Safe to run on several instances at once. */
    long purge(Instant now) {
        long total = 0;
        List<String> symbols = jdbc.queryForList("SELECT symbol FROM instruments", String.class);
        for (var e : KEEP.entrySet()) {
            Timestamp cutoff = Timestamp.from(now.minus(e.getValue()));
            for (String symbol : symbols) { // per symbol, so each delete uses the (symbol, timeframe, open_time) key
                int n;
                do {
                    n = jdbc.update("""
                        DELETE FROM candles WHERE ctid IN (
                          SELECT ctid FROM candles WHERE symbol = ? AND timeframe = ? AND open_time < ? LIMIT ?)""",
                        symbol, e.getKey().name(), cutoff, BATCH);
                    total += n;
                } while (n == BATCH);
            }
        }
        if (total > 0) log.info("Candle retention deleted {} old candles", total);
        return total;
    }
}
