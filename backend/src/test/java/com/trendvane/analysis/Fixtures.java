package com.trendvane.analysis;

import com.trendvane.instrument.Instrument;
import com.trendvane.marketdata.Candle;
import com.trendvane.marketdata.Quote;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntToDoubleFunction;

/** Synthetic series for tests only (never used at runtime: the app shows no fabricated data). */
public final class Fixtures {

    public static final Instrument BTC = new Instrument("BTCUSD", "CRYPTO", "Bitcoin", new BigDecimal("0.01"), 2,
        BigDecimal.ONE, new BigDecimal("0.01"), new BigDecimal("0.01"), new BigDecimal("10"), "USD", "BINANCE", "BTCUSDT", true);

    public static IntToDoubleFunction UP = i -> 100 + 0.1 * i + 2 * Math.sin(i / 5.0);
    public static IntToDoubleFunction DOWN = i -> 200 - 0.1 * i + 2 * Math.sin(i / 5.0);
    public static IntToDoubleFunction RANGE = i -> 100 + 2 * Math.sin(i / 5.0);

    /** n complete hourly bars, the last closing at the current hour. */
    public static List<Candle> hourly(int n, IntToDoubleFunction path) {
        Instant start = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(n, ChronoUnit.HOURS);
        List<Candle> out = new ArrayList<>();
        double prev = path.applyAsDouble(0);
        for (int i = 0; i < n; i++) {
            double c = path.applyAsDouble(i);
            out.add(new Candle(start.plus(i, ChronoUnit.HOURS), bd(prev), bd(Math.max(prev, c) + 0.3), bd(Math.min(prev, c) - 0.3),
                bd(c), BigDecimal.TEN, true));
            prev = c;
        }
        return out;
    }

    public static Quote quote(double mid) {
        return new Quote("BTCUSD", bd(mid - 0.05), bd(mid + 0.05), Instant.now(), "BINANCE");
    }

    static BigDecimal bd(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_EVEN);
    }

    private Fixtures() {
    }
}
