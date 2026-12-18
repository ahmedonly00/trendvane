package com.trendvane.marketdata;

import java.sql.Timestamp;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class CandleStore {

    private final JdbcTemplate jdbc;

    CandleStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void upsert(String symbol, Timeframe tf, String source, List<Candle> candles) {
        jdbc.batchUpdate("""
            INSERT INTO candles (symbol, timeframe, open_time, open, high, low, close, volume, complete, source)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (symbol, timeframe, open_time) DO UPDATE SET open = EXCLUDED.open, high = EXCLUDED.high,
              low = EXCLUDED.low, close = EXCLUDED.close, volume = EXCLUDED.volume, complete = EXCLUDED.complete,
              source = EXCLUDED.source, ingested_at = now()
            WHERE NOT candles.complete
            """, candles, 500, (ps, c) -> {
            ps.setString(1, symbol);
            ps.setString(2, tf.name());
            ps.setTimestamp(3, Timestamp.from(c.openTime()));
            ps.setBigDecimal(4, c.open());
            ps.setBigDecimal(5, c.high());
            ps.setBigDecimal(6, c.low());
            ps.setBigDecimal(7, c.close());
            ps.setBigDecimal(8, c.volume());
            ps.setBoolean(9, c.complete());
            ps.setString(10, source);
        });
    }

    /** Newest {@code limit} bars, returned oldest first. */
    List<Candle> latest(String symbol, Timeframe tf, int limit) {
        List<Candle> rows = jdbc.query("""
            SELECT open_time, open, high, low, close, volume, complete FROM candles
            WHERE symbol = ? AND timeframe = ? ORDER BY open_time DESC LIMIT ?
            """, (rs, i) -> new Candle(rs.getTimestamp(1).toInstant(), rs.getBigDecimal(2), rs.getBigDecimal(3),
            rs.getBigDecimal(4), rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getBoolean(7)), symbol, tf.name(), limit);
        return rows.reversed();
    }

    String sourceOf(String symbol, Timeframe tf) {
        return jdbc.query("SELECT source FROM candles WHERE symbol = ? AND timeframe = ? ORDER BY open_time DESC LIMIT 1",
            rs -> rs.next() ? rs.getString(1) : "NONE", symbol, tf.name());
    }
}
