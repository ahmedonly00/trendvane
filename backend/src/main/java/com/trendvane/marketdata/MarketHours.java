package com.trendvane.marketdata;

import com.trendvane.instrument.Instrument;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Forex, metals and indices trade in trading days that run 17:00 to 17:00 New York time (22:00 UTC in winter, 21:00 in
 * summer). The Saturday and Sunday trading days are closed (Friday 17:00 to Sunday 17:00), and so is every trading day in
 * trendvane.market.holidays. Crypto never closes. Our own rule: the data vendor reports these markets as open regardless.
 * shortcut: one holiday list for all non-crypto classes; Good Friday and US exchange holidays for indices are not modelled.
 */
@Component
public class MarketHours {

    static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
    static final LocalTime ROLLOVER = LocalTime.of(17, 0);
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEEE HH:mm 'UTC'", Locale.ENGLISH)
        .withZone(ZoneOffset.UTC);

    /** Why and until when a market is closed; reason reads after "closed for" ("the weekend", "New Year's Day"). */
    public record Closure(Instant reopensAt, String reason) {
        public String message(String symbol) {
            return "The " + symbol + " market is closed for " + reason + ". It reopens " + WHEN.format(reopensAt) + ".";
        }
    }

    private final Clock clock;
    private final Map<LocalDate, String> holidays;

    @Autowired // the other constructor is for tests
    MarketHours(Clock clock, Environment env) {
        this(clock, Binder.get(env).bind("trendvane.market.holidays", Bindable.mapOf(LocalDate.class, String.class))
            .orElse(Map.of()));
    }

    MarketHours(Clock clock, Map<LocalDate, String> holidays) {
        this.clock = clock;
        this.holidays = Map.copyOf(holidays);
    }

    public boolean isOpen(Instrument inst) {
        return closure(inst).isEmpty();
    }

    /** Empty while the instrument's market is open. */
    public Optional<Closure> closure(Instrument inst) {
        return closureAt(inst.assetClass(), clock.instant());
    }

    Optional<Closure> closureAt(String assetClass, Instant t) {
        if ("CRYPTO".equals(assetClass)) return Optional.empty();
        LocalDate day = tradingDay(t);
        String reason = reason(day);
        if (reason == null) return Optional.empty();
        LocalDate next = day.plusDays(1);
        while (reason(next) != null) next = next.plusDays(1); // holidays next to a weekend chain together
        return Optional.of(new Closure(next.minusDays(1).atTime(ROLLOVER).atZone(NEW_YORK).toInstant(), reason));
    }

    /** The trading day t belongs to: from 17:00 New York it is already the next calendar day's. */
    static LocalDate tradingDay(Instant t) {
        ZonedDateTime ny = t.atZone(NEW_YORK);
        return ny.toLocalTime().isBefore(ROLLOVER) ? ny.toLocalDate() : ny.toLocalDate().plusDays(1);
    }

    /** Null if the trading day is open. */
    private String reason(LocalDate day) {
        if (day.getDayOfWeek() == DayOfWeek.SATURDAY || day.getDayOfWeek() == DayOfWeek.SUNDAY) return "the weekend";
        return holidays.get(day);
    }
}
