package com.trendvane.backtest;

import com.trendvane.marketdata.Candle;
import com.trendvane.technical.Indicators;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Indicator series a condition can name, computed once over the bars; values before warm-up are NaN. */
final class Operands {

    static final Set<String> NAMES = Set.of("open", "high", "low", "close", "ema20", "ema50", "ema200", "sma20", "sma50",
        "rsi14", "atr14", "macd", "macdSignal", "macdHist", "bbUpper", "bbMiddle", "bbLower");

    private final Map<String, double[]> series = new HashMap<>();

    Operands(List<Candle> bars) {
        int n = bars.size();
        double[] open = new double[n], close = Indicators.closes(bars), high = Indicators.highs(bars), low = Indicators.lows(bars);
        for (int i = 0; i < n; i++) open[i] = bars.get(i).open().doubleValue();
        series.put("open", open);
        series.put("high", high);
        series.put("low", low);
        series.put("close", close);
        series.put("ema20", Indicators.ema(close, 20));
        series.put("ema50", Indicators.ema(close, 50));
        series.put("ema200", Indicators.ema(close, 200));
        series.put("sma20", Indicators.sma(close, 20));
        series.put("sma50", Indicators.sma(close, 50));
        series.put("rsi14", Indicators.rsi(close, 14));
        series.put("atr14", Indicators.atr(high, low, close, 14));
        Indicators.Macd m = Indicators.macd(close, 12, 26, 9);
        series.put("macd", m.line());
        series.put("macdSignal", m.signal());
        series.put("macdHist", m.histogram());
        Indicators.Bands bb = Indicators.bollinger(close, 20, 2);
        series.put("bbUpper", bb.upper());
        series.put("bbMiddle", bb.middle());
        series.put("bbLower", bb.lower());
    }

    /** A name from NAMES or a numeric constant (validated beforehand). */
    double value(String operand, int i) {
        double[] s = series.get(operand);
        return s != null ? s[i] : Double.parseDouble(operand);
    }

    double atr(int i) {
        return series.get("atr14")[i];
    }

    /** Comparisons with NaN are false, so conditions stay false until their indicators have warmed up. */
    boolean holds(StrategyDefinition.Condition c, int i) {
        double l = value(c.left(), i), r = value(c.right(), i);
        return switch (c.op()) {
            case "gt" -> l > r;
            case "lt" -> l < r;
            case "crossesAbove" -> i > 0 && value(c.left(), i - 1) <= value(c.right(), i - 1) && l > r;
            case "crossesBelow" -> i > 0 && value(c.left(), i - 1) >= value(c.right(), i - 1) && l < r;
            default -> throw new IllegalArgumentException("unknown op " + c.op());
        };
    }

    boolean allHold(List<StrategyDefinition.Condition> cs, int i) {
        if (cs.isEmpty()) return false;
        for (StrategyDefinition.Condition c : cs) if (!holds(c, i)) return false;
        return true;
    }
}
