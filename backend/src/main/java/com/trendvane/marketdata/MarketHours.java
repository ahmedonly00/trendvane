package com.trendvane.marketdata;

import com.trendvane.instrument.Instrument;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * Forex, metals and indices trade from Sunday 17:00 to Friday 17:00 New York time (22:00 UTC in winter, 21:00 in
 * summer); crypto never closes. Our own rule: the data vendor reports these markets as open at weekends too.
 * shortcut: holidays (e.g. 25 Dec, 1 Jan) and index daily breaks are not modelled; add a holiday calendar before launch.
 */
@Component
public class MarketHours {

    static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
    static final LocalTime ROLLOVER = LocalTime.of(17, 0);
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEEE HH:mm 'UTC'", Locale.ENGLISH)
        .withZone(ZoneOffset.UTC);

    private final Clock clock;

    MarketHours(Clock clock) {
        this.clock = clock;
    }

    public boolean isOpen(Instrument inst) {
        return isOpen(inst.assetClass(), clock.instant());
    }

    /** When the instrument's market opens again, or null while it is open. */
    public Instant reopensAt(Instrument inst) {
        Instant now = clock.instant();
        return isOpen(inst.assetClass(), now) ? null : nextOpen(now);
    }

    public static String closedMessage(String symbol, Instant reopensAt) {
        return "The " + symbol + " market is closed for the weekend. It reopens " + WHEN.format(reopensAt) + ".";
    }

    static boolean isOpen(String assetClass, Instant t) {
        if ("CRYPTO".equals(assetClass)) return true;
        ZonedDateTime ny = t.atZone(NEW_YORK);
        return switch (ny.getDayOfWeek()) {
            case SATURDAY -> false;
            case FRIDAY -> ny.toLocalTime().isBefore(ROLLOVER);
            case SUNDAY -> !ny.toLocalTime().isBefore(ROLLOVER);
            default -> true;
        };
    }

    /** The next Sunday 17:00 New York at or after t (only meaningful while closed). */
    static Instant nextOpen(Instant t) {
        ZonedDateTime ny = t.atZone(NEW_YORK);
        ZonedDateTime open = ny.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)).with(ROLLOVER);
        return (open.isAfter(ny) ? open : open.plusWeeks(1)).toInstant();
    }
}
