package com.trendvane.marketdata;

import java.time.Instant;
import java.util.List;

public record CandleSeries(String symbol, Timeframe timeframe, String source, Instant asOf, DataStatus dataStatus,
                           String message, List<Candle> candles) {

    public List<Candle> completeCandles() {
        return candles.stream().filter(Candle::complete).toList();
    }
}
