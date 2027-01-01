package com.trendvane.marketdata;

import com.trendvane.instrument.Instrument;
import java.time.Duration;
import java.util.List;

/** Port to an external market-data vendor. Implementations must never fabricate data. */
interface MarketDataProvider {

    /** Matches {@code instruments.provider}. */
    String id();

    /** Label stored with candles and returned to clients, e.g. OANDA_PRACTICE. */
    String sourceLabel();

    boolean isConfigured();

    /** Most recent {@code count} bars, oldest first, including the forming bar. */
    List<Candle> candles(Instrument instrument, Timeframe tf, int count);

    Quote quote(Instrument instrument);

    /** Provider-specific figures for the admin health view, such as request budget use. */
    default java.util.Map<String, Object> details() {
        return java.util.Map.of();
    }

    /** How long a quote is served from cache. */
    default Duration quoteTtl() {
        return Duration.ofSeconds(3);
    }

    /** How long stored candles count as current before the vendor is asked again. */
    default Duration candleTtl(Timeframe tf) {
        return tf.compareTo(Timeframe.M30) <= 0 ? Duration.ofSeconds(20) : Duration.ofSeconds(60);
    }
}
