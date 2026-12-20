package com.trendvane.marketdata;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Boundaries in New York time: Friday 17:00 closes, Sunday 17:00 opens; UTC moves an hour with daylight saving. */
class MarketHoursTest {

    static boolean fx(String utc) {
        return MarketHours.isOpen("FX", Instant.parse(utc));
    }

    @Test
    void winterWeekendIsFriday22ToSunday22Utc() {
        assertThat(fx("2026-12-18T21:59:59Z")).isTrue();   // Friday
        assertThat(fx("2026-12-18T22:00:00Z")).isFalse();
        assertThat(fx("2026-12-19T12:00:00Z")).isFalse();  // Saturday
        assertThat(fx("2026-12-20T21:59:59Z")).isFalse();  // Sunday
        assertThat(fx("2026-12-20T22:00:00Z")).isTrue();
        assertThat(fx("2026-12-21T03:00:00Z")).isTrue();   // Monday
    }

    @Test
    void summerWeekendFollowsNewYorkDaylightSaving() {
        assertThat(fx("2026-07-17T20:59:59Z")).isTrue();   // Friday, EDT
        assertThat(fx("2026-07-17T21:00:00Z")).isFalse();
        assertThat(fx("2026-07-19T20:59:59Z")).isFalse();  // Sunday
        assertThat(fx("2026-07-19T21:00:00Z")).isTrue();
    }

    @Test
    void cryptoNeverCloses() {
        assertThat(MarketHours.isOpen("CRYPTO", Instant.parse("2026-12-19T12:00:00Z"))).isTrue();
        assertThat(MarketHours.isOpen("METAL", Instant.parse("2026-12-19T12:00:00Z"))).isFalse();
        assertThat(MarketHours.isOpen("INDEX", Instant.parse("2026-12-19T12:00:00Z"))).isFalse();
    }

    @Test
    void nextOpenIsTheComingSundayRollover() {
        assertThat(MarketHours.nextOpen(Instant.parse("2026-12-18T23:00:00Z"))).isEqualTo("2026-12-20T22:00:00Z");
        assertThat(MarketHours.nextOpen(Instant.parse("2026-12-20T21:59:00Z"))).isEqualTo("2026-12-20T22:00:00Z");
        assertThat(MarketHours.nextOpen(Instant.parse("2026-07-18T10:00:00Z"))).isEqualTo("2026-07-19T21:00:00Z");
        assertThat(MarketHours.closedMessage("EURUSD", Instant.parse("2026-12-20T22:00:00Z")))
            .isEqualTo("The EURUSD market is closed for the weekend. It reopens Sunday 22:00 UTC.");
    }
}
