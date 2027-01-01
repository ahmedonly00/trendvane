package com.trendvane.marketdata;

import com.trendvane.shared.ApiException;
import java.time.Duration;
import org.springframework.http.HttpStatus;

public enum Timeframe {
    M1(Duration.ofMinutes(1), "M1", "1m"),
    M5(Duration.ofMinutes(5), "M5", "5m"),
    M15(Duration.ofMinutes(15), "M15", "15m"),
    M30(Duration.ofMinutes(30), "M30", "30m"),
    H1(Duration.ofHours(1), "H1", "1h"),
    H4(Duration.ofHours(4), "H4", "4h"),
    D1(Duration.ofDays(1), "D", "1d"),
    W1(Duration.ofDays(7), "W", "1w");

    private final Duration duration;
    private final String oanda;
    private final String binance;

    Timeframe(Duration duration, String oanda, String binance) {
        this.duration = duration;
        this.oanda = oanda;
        this.binance = binance;
    }

    public Duration duration() { return duration; }
    String oanda() { return oanda; }
    String binance() { return binance; }

    /** The next-higher timeframe used for trend context in analysis. */
    public Timeframe higher() {
        return switch (this) {
            case M1 -> M15;
            case M5 -> M30;
            case M15 -> H1;
            case M30, H1 -> H4;
            case H4 -> D1;
            case D1, W1 -> W1;
        };
    }

    public static Timeframe parse(String s) {
        try {
            return valueOf(s.toUpperCase());
        } catch (RuntimeException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Unsupported timeframe " + s);
        }
    }
}
