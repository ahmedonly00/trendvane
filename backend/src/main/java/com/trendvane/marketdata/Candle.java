package com.trendvane.marketdata;

import java.math.BigDecimal;
import java.time.Instant;

/** One OHLC bar. {@code complete=false} marks the still-forming current bar. */
public record Candle(Instant openTime, BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close,
                     BigDecimal volume, boolean complete) {

    boolean isSane() {
        return low.signum() > 0 && low.compareTo(open.min(close)) <= 0 && high.compareTo(open.max(close)) >= 0;
    }
}
