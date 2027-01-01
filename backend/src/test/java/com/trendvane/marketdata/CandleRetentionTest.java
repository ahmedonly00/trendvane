package com.trendvane.marketdata;

import static org.assertj.core.api.Assertions.assertThat;

import com.trendvane.IntegrationTest;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

@IntegrationTest
class CandleRetentionTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired CandleRetention retention;

    private void bar(String tf, Instant t) {
        jdbc.update("""
            INSERT INTO candles (symbol, timeframe, open_time, open, high, low, close, complete, source)
            VALUES ('BTCUSD', ?, ?, 100, 101, 99, 100, true, 'TEST')""", tf, Timestamp.from(t));
    }

    private long count(String tf) {
        return jdbc.queryForObject("SELECT count(*) FROM candles WHERE symbol = 'BTCUSD' AND timeframe = ? AND source = 'TEST'", Long.class, tf);
    }

    @Test
    void deletesOnlyBarsOlderThanTheirTimeframesWindow() {
        jdbc.update("DELETE FROM candles WHERE symbol = 'BTCUSD'");
        Instant now = Instant.parse("2027-01-02T03:30:00Z");
        for (int i = 0; i < 6000; i++) bar("M1", now.minus(8, ChronoUnit.DAYS).minus(i, ChronoUnit.MINUTES)); // > one batch
        bar("M1", now.minus(6, ChronoUnit.DAYS));
        bar("H1", now.minus(399, ChronoUnit.DAYS));
        bar("H1", now.minus(401, ChronoUnit.DAYS));
        bar("H4", now.minus(3000, ChronoUnit.DAYS)); // kept forever

        assertThat(retention.purge(now)).isEqualTo(6001);
        assertThat(count("M1")).isEqualTo(1);
        assertThat(count("H1")).isEqualTo(1);
        assertThat(count("H4")).isEqualTo(1);
        assertThat(retention.purge(now)).isZero(); // nothing left to do
    }
}
