package com.trendvane.marketdata;

import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Rejects insane or out-of-order bars before they are stored. Invalid bars are dropped and logged, never repaired. */
final class CandleValidator {

    private static final Logger log = LoggerFactory.getLogger(CandleValidator.class);

    private CandleValidator() {
    }

    static List<Candle> clean(String symbol, Timeframe tf, List<Candle> in) {
        List<Candle> out = new ArrayList<>(in.size());
        int dropped = 0;
        for (Candle c : in) {
            boolean ordered = out.isEmpty() || c.openTime().isAfter(out.getLast().openTime());
            if (c.isSane() && ordered) out.add(c);
            else dropped++;
        }
        if (dropped > 0) log.warn("Dropped {} invalid candles for {} {}", dropped, symbol, tf);
        return out;
    }
}
