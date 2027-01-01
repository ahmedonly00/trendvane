package com.trendvane.marketdata;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Trading days run 17:00 to 17:00 New York; UTC moves an hour with daylight saving. */
class MarketHoursTest {

    static final MarketHours HOURS = new MarketHours(Clock.systemUTC(), Map.of(
        LocalDate.parse("2026-12-25"), "Christmas Day",
        LocalDate.parse("2027-01-01"), "New Year's Day",
        LocalDate.parse("2027-07-05"), "Independence Day (observed)")); // a Monday, to test a mid-week holiday

    static Optional<MarketHours.Closure> fx(String utc) {
        return HOURS.closureAt("FX", Instant.parse(utc));
    }

    static boolean open(String utc) {
        return fx(utc).isEmpty();
    }

    @Test
    void winterWeekendIsFriday22ToSunday22Utc() {
        assertThat(open("2026-12-11T21:59:59Z")).isTrue();   // Friday
        assertThat(open("2026-12-11T22:00:00Z")).isFalse();
        assertThat(fx("2026-12-12T12:00:00Z").get().reason()).isEqualTo("the weekend");
        assertThat(open("2026-12-13T21:59:59Z")).isFalse();  // Sunday
        assertThat(open("2026-12-13T22:00:00Z")).isTrue();
    }

    @Test
    void summerWeekendFollowsNewYorkDaylightSaving() {
        assertThat(open("2026-07-17T20:59:59Z")).isTrue();
        assertThat(open("2026-07-17T21:00:00Z")).isFalse();
        assertThat(open("2026-07-19T20:59:59Z")).isFalse();
        assertThat(open("2026-07-19T21:00:00Z")).isTrue();
    }

    @Test
    void holidayOnAFridayChainsIntoTheWeekend() {
        assertThat(open("2026-12-24T21:59:59Z")).isTrue();   // Thursday before Christmas
        MarketHours.Closure xmas = fx("2026-12-24T22:00:00Z").get();
        assertThat(xmas.reason()).isEqualTo("Christmas Day");
        assertThat(xmas.reopensAt()).isEqualTo("2026-12-27T22:00:00Z"); // Sunday evening, not Friday 17:00 NY
        assertThat(fx("2026-12-26T12:00:00Z").get().reason()).isEqualTo("the weekend");
        MarketHours.Closure newYear = fx("2027-01-01T12:00:00Z").get();
        assertThat(newYear.reason()).isEqualTo("New Year's Day");
        assertThat(newYear.reopensAt()).isEqualTo("2027-01-03T22:00:00Z");
        assertThat(newYear.message("EURUSD")).isEqualTo("The EURUSD market is closed for New Year's Day. It reopens Sunday 22:00 UTC.");
    }

    @Test
    void midWeekHolidayReopensThatDayAt17NewYork() {
        // Monday 5 July 2027 is a holiday: its trading day starts Sunday 17:00, so Sunday evening stays closed
        assertThat(fx("2027-07-04T22:00:00Z").get().reason()).isEqualTo("Independence Day (observed)");
        assertThat(fx("2027-07-04T22:00:00Z").get().reopensAt()).isEqualTo("2027-07-05T21:00:00Z"); // Monday 17:00 EDT
        assertThat(open("2027-07-05T21:00:00Z")).isTrue();
    }

    @Test
    void cryptoNeverClosesAndWeekendMessageIsUnchanged() {
        assertThat(HOURS.closureAt("CRYPTO", Instant.parse("2027-01-01T12:00:00Z"))).isEmpty();
        assertThat(HOURS.closureAt("METAL", Instant.parse("2026-12-12T12:00:00Z"))).isPresent();
        assertThat(HOURS.closureAt("INDEX", Instant.parse("2027-01-01T12:00:00Z"))).isPresent();
        assertThat(fx("2026-12-19T12:00:00Z").get().message("EURUSD"))
            .isEqualTo("The EURUSD market is closed for the weekend. It reopens Sunday 22:00 UTC.");
    }
}
