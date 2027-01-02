package com.trendvane.analysis;

import com.trendvane.instrument.Instrument;
import com.trendvane.marketdata.Candle;
import com.trendvane.marketdata.Quote;
import com.trendvane.marketdata.Timeframe;
import com.trendvane.technical.FairValueGaps;
import com.trendvane.technical.Indicators;
import com.trendvane.technical.Levels;
import com.trendvane.technical.OrderBlocks;
import com.trendvane.technical.Swings;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Deterministic engine {@value #VERSION}: every number in an analysis comes from here, never from the LLM.
 * Pure function of its inputs so it can be tested with fixtures. Rules follow docs/architecture/ai-analysis-design.md §3.
 */
public final class AnalysisEngine {

    public static final String VERSION = "ta-1.2.0";
    static final int MIN_BARS = 210;
    static final double MIN_RR = 1.5;
    // 90 s: Twelve Data timestamps have minute resolution (see RiskEngine.maxQuoteAge).
    static final Duration MAX_QUOTE_AGE = Duration.ofSeconds(90);

    public enum Bias { BULLISH, BEARISH, RANGE }

    public enum Status { SETUP, NO_TRADE }

    public record Setup(String direction, BigDecimal entry, BigDecimal stopLoss, BigDecimal takeProfit1,
                        BigDecimal takeProfit2, BigDecimal riskReward, int confluenceScore, String confluenceBand,
                        List<String> confluenceFactors) {
    }

    public record Result(Status status, Setup setup, List<String> noTradeReasons, Map<String, Object> facts) {
    }

    private AnalysisEngine() {
    }

    /** marketOpen comes from MarketHours: a setup is not offered while the market cannot be traded. */
    public static Result evaluate(Instrument inst, Timeframe tf, Timeframe htf, List<Candle> tfBars, List<Candle> htfBars,
                                  Quote quote, Instant now, boolean marketOpen) {
        int prec = inst.pricePrecision();
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("symbol", inst.symbol());
        facts.put("timeframe", tf.name());
        facts.put("higherTimeframe", htf.name());
        facts.put("minRiskReward", "1.5");

        List<String> dataReasons = new ArrayList<>();
        if (tfBars.size() < MIN_BARS || htfBars.size() < MIN_BARS) dataReasons.add("INSUFFICIENT_HISTORY");
        if (!tfBars.isEmpty()) {
            Instant lastClose = tfBars.getLast().openTime().plus(tf.duration());
            if (lastClose.plus(tf.duration().multipliedBy(2)).isBefore(now)) dataReasons.add("DATA_STALE");
        }
        if (!marketOpen) dataReasons.add("MARKET_CLOSED");
        if (quote == null || !quote.isFresh(MAX_QUOTE_AGE, now)) dataReasons.add("QUOTE_STALE");
        if (quote != null) facts.put("price", Map.of("bid", fmt(quote.bid(), prec), "ask", fmt(quote.ask(), prec)));
        if (dataReasons.contains("INSUFFICIENT_HISTORY")) {
            // Not enough bars for EMA200 etc.: say so rather than compute on a short series.
            facts.put("noTradeReasons", dataReasons);
            return new Result(Status.NO_TRADE, null, dataReasons, facts);
        }

        Frame f = Frame.of(tfBars);
        Frame h = Frame.of(htfBars);
        Bias tfBias = bias(f);
        Bias htfBias = tf == htf ? tfBias : bias(h); // W1 is the top timeframe, so it is its own HTF
        double atr = f.atr;
        double tol = 0.25 * atr;
        double ref = quote != null ? quote.mid().doubleValue() : f.close;
        Levels.SupportResistance sr = Levels.around(f.swings, ref, tol, 3);

        facts.put("trend", Map.of("timeframeBias", tfBias.name(), "higherTimeframeBias", htfBias.name()));
        Map<String, Object> ind = new LinkedHashMap<>();
        ind.put("close", fmt(f.close, prec));
        ind.put("ema20", fmt(f.ema20, prec));
        ind.put("ema50", fmt(f.ema50, prec));
        ind.put("ema200", fmt(f.ema200, prec));
        ind.put("rsi14", fmt(f.rsi, 1));
        ind.put("atr14", fmt(atr, prec));
        ind.put("macdHistogram", fmt(f.macdHist, prec + 1));
        ind.put("bollingerUpper", fmt(f.bbUpper, prec));
        ind.put("bollingerLower", fmt(f.bbLower, prec));
        ind.put("higherTimeframeEma50", fmt(h.ema50, prec));
        ind.put("higherTimeframeEma200", fmt(h.ema200, prec));
        facts.put("indicators", ind);
        facts.put("structure", Map.of(
            "pattern", f.structure,
            "lastSwingHigh", f.lastHigh == null ? "none" : fmt(f.lastHigh.price(), prec),
            "lastSwingLow", f.lastLow == null ? "none" : fmt(f.lastLow.price(), prec),
            "breakOfStructure", f.breakOfStructure));
        facts.put("levels", Map.of(
            "supports", sr.supports().stream().map(l -> fmt(l.price(), prec)).toList(),
            "resistances", sr.resistances().stream().map(l -> fmt(l.price(), prec)).toList()));
        facts.put("zones", Map.of(
            "support", sr.supports().stream().map(l -> zone(l, prec)).toList(),
            "resistance", sr.resistances().stream().map(l -> zone(l, prec)).toList()));
        facts.put("fairValueGaps", FairValueGaps.open(Indicators.highs(tfBars), Indicators.lows(tfBars), 100, 0.1 * atr).stream()
            .sorted(Comparator.comparingDouble(g -> Math.max(0, Math.max(g.low() - ref, ref - g.high()))))
            .limit(4).map(g -> gap(g, prec)).toList());
        facts.put("orderBlocks", OrderBlocks.open(Indicators.opens(tfBars), Indicators.highs(tfBars), Indicators.lows(tfBars),
                Indicators.closes(tfBars), f.swings, 100).stream()
            .sorted(Comparator.comparingDouble(b -> Math.max(0, Math.max(b.low() - ref, ref - b.high()))))
            .limit(4).map(b -> block(b, prec)).toList());
        int pct = atrPercentile(f.atrSeries);
        String regime = pct > 95 ? "EXTREME" : pct > 75 ? "HIGH" : pct < 25 ? "LOW" : "NORMAL";
        facts.put("volatility", Map.of("regime", regime, "atrPercentile", String.valueOf(pct)));
        facts.put("scenarios", scenarios(sr, prec));

        List<String> reasons = new ArrayList<>(dataReasons);
        if (regime.equals("EXTREME")) reasons.add("VOLATILITY_EXTREME");
        Setup setup = null;
        if (tfBias == Bias.RANGE) {
            reasons.add("RANGE_NO_EDGE");
        } else if (htfBias != tfBias) {
            reasons.add("HTF_CONFLICT");
        } else if (quote != null) {
            boolean longSide = tfBias == Bias.BULLISH;
            setup = buildSetup(longSide, f, sr, quote, prec, regime, reasons);
        }
        if (!reasons.isEmpty()) setup = null;
        facts.put("noTradeReasons", reasons);
        if (setup != null) facts.put("setup", setupFacts(setup, prec));
        return new Result(setup == null ? Status.NO_TRADE : Status.SETUP, setup, reasons, facts);
    }

    private static Setup buildSetup(boolean longSide, Frame f, Levels.SupportResistance sr, Quote q, int prec,
                                    String regime, List<String> reasons) {
        double atr = f.atr;
        double entry = (longSide ? q.ask() : q.bid()).doubleValue();
        List<Levels.Level> near = longSide ? sr.supports() : sr.resistances();
        List<Levels.Level> far = longSide ? sr.resistances() : sr.supports();
        boolean atLevel = Math.abs(entry - f.ema50) <= 0.5 * atr
            || (!near.isEmpty() && Math.abs(entry - near.getFirst().price()) <= 0.5 * atr);
        boolean rsiZone = longSide ? f.rsi >= 40 && f.rsi <= 65 : f.rsi >= 35 && f.rsi <= 60;
        if (!atLevel) reasons.add("NOT_AT_LEVEL");
        if (!rsiZone) reasons.add("RSI_OUT_OF_ZONE");

        Swings.Swing stopSwing = lastSwingBeyond(f.swings, entry, longSide);
        if (stopSwing == null) {
            reasons.add("NO_STOP_LEVEL");
            return null;
        }
        double sl = longSide ? stopSwing.price() - 0.2 * atr : stopSwing.price() + 0.2 * atr;
        double risk = Math.abs(entry - sl);
        if (risk < 0.5 * atr) reasons.add("STOP_TOO_TIGHT");
        if (risk > 3 * atr) reasons.add("STOP_TOO_WIDE");
        double sign = longSide ? 1 : -1;
        List<Double> targets = far.stream().map(Levels.Level::price).filter(p -> (p - entry) * sign > 0).toList();
        double tp1 = targets.isEmpty() ? entry + sign * 2 * risk : targets.getFirst();
        double tp2 = targets.size() > 1 ? targets.get(1) : entry + sign * Math.max(2 * risk, Math.abs(tp1 - entry) * 1.5);
        double rr = Math.abs(tp1 - entry) / risk;
        if (rr < MIN_RR) reasons.add("RR_BELOW_MIN");

        List<String> factors = new ArrayList<>(List.of("HTF_ALIGNED"));
        int score = 25;
        if (atLevel) { score += 20; factors.add("AT_LEVEL"); }
        if (rsiZone) { score += 15; factors.add("RSI_ZONE"); }
        if (rr >= 2) { score += 15; factors.add("RR_2_PLUS"); }
        if (regime.equals("NORMAL")) { score += 10; factors.add("VOLATILITY_NORMAL"); }
        if (f.macdHist * sign > 0) { score += 15; factors.add("MACD_AGREES"); }
        String band = score >= 70 ? "HIGH" : score >= 50 ? "MODERATE" : "LOW";
        return new Setup(longSide ? "BUY" : "SELL", bd(entry, prec), bd(sl, prec), bd(tp1, prec), bd(tp2, prec),
            bd(rr, 2), score, band, factors);
    }

    private static Map<String, Object> setupFacts(Setup s, int prec) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("direction", s.direction());
        m.put("entry", s.entry().toPlainString());
        m.put("stopLoss", s.stopLoss().toPlainString());
        m.put("takeProfit1", s.takeProfit1().toPlainString());
        m.put("takeProfit2", s.takeProfit2().toPlainString());
        m.put("riskReward", s.riskReward().toPlainString());
        m.put("confluenceScore", String.valueOf(s.confluenceScore()));
        m.put("confluenceBand", s.confluenceBand());
        m.put("confluenceFactors", s.confluenceFactors());
        return m;
    }

    private static Map<String, Object> scenarios(Levels.SupportResistance sr, int prec) {
        Map<String, Object> m = new LinkedHashMap<>();
        List<Levels.Level> r = sr.resistances(), s = sr.supports();
        if (!r.isEmpty()) m.put("bullish", Map.of("trigger", "acceptance above " + fmt(r.getFirst().price(), prec),
            "target", r.size() > 1 ? fmt(r.get(1).price(), prec) : "none", "invalidation", s.isEmpty() ? "none" : fmt(s.getFirst().price(), prec)));
        if (!s.isEmpty()) m.put("bearish", Map.of("trigger", "acceptance below " + fmt(s.getFirst().price(), prec),
            "target", s.size() > 1 ? fmt(s.get(1).price(), prec) : "none", "invalidation", r.isEmpty() ? "none" : fmt(r.getFirst().price(), prec)));
        return m;
    }

    private static Map<String, Object> zone(Levels.Level l, int prec) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("low", fmt(l.low(), prec));
        m.put("high", fmt(l.high(), prec));
        m.put("touches", String.valueOf(l.touches()));
        return m;
    }

    private static Map<String, Object> gap(FairValueGaps.Gap g, int prec) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", g.type().name());
        m.put("low", fmt(g.low(), prec));
        m.put("high", fmt(g.high(), prec));
        return m;
    }

    private static Map<String, Object> block(OrderBlocks.Block b, int prec) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", b.type().name());
        m.put("low", fmt(b.low(), prec));
        m.put("high", fmt(b.high(), prec));
        return m;
    }

    static Bias bias(Frame f) {
        if (f.close > f.ema200 && f.ema50 > f.ema200 && f.structure.equals("HH/HL")) return Bias.BULLISH;
        if (f.close < f.ema200 && f.ema50 < f.ema200 && f.structure.equals("LH/LL")) return Bias.BEARISH;
        return Bias.RANGE;
    }

    /** Most recent confirmed swing low below (long) or swing high above (short) the entry. */
    private static Swings.Swing lastSwingBeyond(List<Swings.Swing> swings, double entry, boolean longSide) {
        for (int i = swings.size() - 1; i >= 0; i--) {
            Swings.Swing s = swings.get(i);
            if (longSide && s.type() == Swings.Type.LOW && s.price() < entry) return s;
            if (!longSide && s.type() == Swings.Type.HIGH && s.price() > entry) return s;
        }
        return null;
    }

    static int atrPercentile(double[] atr) {
        double[] v = Arrays.stream(atr).filter(d -> !Double.isNaN(d)).toArray();
        if (v.length == 0) return 50;
        double last = v[v.length - 1];
        long below = Arrays.stream(v).filter(d -> d < last).count();
        return (int) Math.round(100.0 * below / v.length);
    }

    static String fmt(double v, int scale) {
        return Double.isNaN(v) ? "n/a" : bd(v, scale).toPlainString();
    }

    static String fmt(BigDecimal v, int scale) {
        return v.setScale(scale, RoundingMode.HALF_EVEN).toPlainString();
    }

    static BigDecimal bd(double v, int scale) {
        return BigDecimal.valueOf(v).setScale(scale, RoundingMode.HALF_EVEN);
    }

    /** Indicator snapshot of one timeframe (last values). */
    record Frame(double close, double ema20, double ema50, double ema200, double rsi, double atr, double[] atrSeries,
                 double macdHist, double bbUpper, double bbLower, List<Swings.Swing> swings, Swings.Swing lastHigh,
                 Swings.Swing lastLow, String structure, String breakOfStructure) {

        static Frame of(List<Candle> bars) {
            double[] c = Indicators.closes(bars), hi = Indicators.highs(bars), lo = Indicators.lows(bars);
            double[] atr = Indicators.atr(hi, lo, c, 14);
            Indicators.Bands bb = Indicators.bollinger(c, 20, 2);
            List<Swings.Swing> swings = Swings.detect(hi, lo, 3);
            List<Swings.Swing> highs = swings.stream().filter(s -> s.type() == Swings.Type.HIGH).toList();
            List<Swings.Swing> lows = swings.stream().filter(s -> s.type() == Swings.Type.LOW).toList();
            String structure = "MIXED";
            if (highs.size() >= 2 && lows.size() >= 2) {
                boolean hh = highs.getLast().price() > highs.get(highs.size() - 2).price();
                boolean hl = lows.getLast().price() > lows.get(lows.size() - 2).price();
                if (hh && hl) structure = "HH/HL";
                else if (!hh && !hl) structure = "LH/LL";
            }
            double close = Indicators.last(c);
            Swings.Swing lastHigh = highs.isEmpty() ? null : highs.getLast();
            Swings.Swing lastLow = lows.isEmpty() ? null : lows.getLast();
            String bos = lastHigh != null && close > lastHigh.price() ? "BULLISH"
                : lastLow != null && close < lastLow.price() ? "BEARISH" : "NONE";
            return new Frame(close, Indicators.last(Indicators.ema(c, 20)), Indicators.last(Indicators.ema(c, 50)),
                Indicators.last(Indicators.ema(c, 200)), Indicators.last(Indicators.rsi(c, 14)), Indicators.last(atr), atr,
                Indicators.last(Indicators.macd(c, 12, 26, 9).histogram()), Indicators.last(bb.upper()),
                Indicators.last(bb.lower()), swings, lastHigh, lastLow, structure, bos);
        }
    }
}
