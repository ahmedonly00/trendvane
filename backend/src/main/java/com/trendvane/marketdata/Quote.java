package com.trendvane.marketdata;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;

/** {@code spreadSimulated}: the vendor gave one last price and bid/ask were derived from a fixed spread. */
public record Quote(String symbol, BigDecimal bid, BigDecimal ask, Instant asOf, String source, boolean spreadSimulated) {

    public Quote(String symbol, BigDecimal bid, BigDecimal ask, Instant asOf, String source) {
        this(symbol, bid, ask, asOf, source, false);
    }

    public BigDecimal mid() {
        return bid.add(ask).divide(BigDecimal.TWO, bid.scale() + 1, RoundingMode.HALF_EVEN);
    }

    public BigDecimal spread() {
        return ask.subtract(bid);
    }

    public boolean isFresh(java.time.Duration maxAge, Instant now) {
        return asOf.plus(maxAge).isAfter(now);
    }
}
