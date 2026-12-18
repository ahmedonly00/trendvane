package com.trendvane.technical;

import com.trendvane.marketdata.CandleSeries;
import com.trendvane.marketdata.DataStatus;
import com.trendvane.marketdata.MarketDataService;
import com.trendvane.marketdata.Timeframe;
import java.util.Arrays;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Indicator series for chart overlays, aligned with the candle times of the same request. */
@RestController
class IndicatorController {

    private static final int WARMUP = 200;
    private final MarketDataService market;

    IndicatorController(MarketDataService market) {
        this.market = market;
    }

    record IndicatorsDto(String symbol, String timeframe, DataStatus dataStatus, long[] times, Map<String, Double[]> series) {
    }

    @GetMapping("/api/v1/instruments/{symbol}/indicators")
    IndicatorsDto indicators(@PathVariable String symbol, @RequestParam(defaultValue = "H1") String tf,
                             @RequestParam(defaultValue = "300") int limit) {
        int n = Math.clamp(limit, 1, MarketDataService.MAX_LIMIT - WARMUP);
        CandleSeries s = market.series(symbol, Timeframe.parse(tf), n + WARMUP);
        var c = s.candles();
        double[] close = Indicators.closes(c), high = Indicators.highs(c), low = Indicators.lows(c);
        int from = Math.max(0, c.size() - n);
        Indicators.Macd macd = Indicators.macd(close, 12, 26, 9);
        Indicators.Bands bb = Indicators.bollinger(close, 20, 2);
        Map<String, Double[]> series = new java.util.LinkedHashMap<>();
        series.put("ema20", tail(Indicators.ema(close, 20), from));
        series.put("ema50", tail(Indicators.ema(close, 50), from));
        series.put("ema200", tail(Indicators.ema(close, 200), from));
        series.put("rsi14", tail(Indicators.rsi(close, 14), from));
        series.put("atr14", tail(Indicators.atr(high, low, close, 14), from));
        series.put("macd", tail(macd.line(), from));
        series.put("macdSignal", tail(macd.signal(), from));
        series.put("macdHist", tail(macd.histogram(), from));
        series.put("bbUpper", tail(bb.upper(), from));
        series.put("bbMiddle", tail(bb.middle(), from));
        series.put("bbLower", tail(bb.lower(), from));
        long[] times = c.subList(from, c.size()).stream().mapToLong(x -> x.openTime().getEpochSecond()).toArray();
        return new IndicatorsDto(s.symbol(), s.timeframe().name(), s.dataStatus(), times, series);
    }

    private static Double[] tail(double[] x, int from) {
        return Arrays.stream(x, from, x.length).mapToObj(v -> Double.isNaN(v) ? null : v).toArray(Double[]::new);
    }
}
