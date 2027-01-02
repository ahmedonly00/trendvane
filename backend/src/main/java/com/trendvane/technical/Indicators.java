package com.trendvane.technical;

import com.trendvane.marketdata.Candle;
import java.util.Arrays;
import java.util.List;

/**
 * Pure indicator maths. Arrays align with the input bars; warm-up positions are NaN.
 * Doubles are fine here: these are analytics, not money. Any value shown to users is
 * rounded to the instrument's precision at the presentation boundary.
 */
public final class Indicators {

    private Indicators() {
    }

    public record Macd(double[] line, double[] signal, double[] histogram) {
    }

    public record Bands(double[] upper, double[] middle, double[] lower) {
    }

    public static double[] closes(List<Candle> c) {
        return c.stream().mapToDouble(x -> x.close().doubleValue()).toArray();
    }

    public static double[] opens(List<Candle> c) {
        return c.stream().mapToDouble(x -> x.open().doubleValue()).toArray();
    }

    public static double[] highs(List<Candle> c) {
        return c.stream().mapToDouble(x -> x.high().doubleValue()).toArray();
    }

    public static double[] lows(List<Candle> c) {
        return c.stream().mapToDouble(x -> x.low().doubleValue()).toArray();
    }

    public static double[] sma(double[] x, int p) {
        double[] out = nan(x.length);
        double sum = 0;
        for (int i = 0; i < x.length; i++) {
            sum += x[i];
            if (i >= p) sum -= x[i - p];
            if (i >= p - 1) out[i] = sum / p;
        }
        return out;
    }

    /** EMA seeded with the SMA of the first {@code p} values; tolerates a leading NaN warm-up. */
    public static double[] ema(double[] x, int p) {
        double[] out = nan(x.length);
        int start = 0;
        while (start < x.length && Double.isNaN(x[start])) start++;
        if (x.length - start < p) return out;
        double k = 2.0 / (p + 1);
        double seed = 0;
        for (int i = start; i < start + p; i++) seed += x[i];
        out[start + p - 1] = seed / p;
        for (int i = start + p; i < x.length; i++) out[i] = x[i] * k + out[i - 1] * (1 - k);
        return out;
    }

    /** Wilder's RSI. */
    public static double[] rsi(double[] close, int p) {
        double[] out = nan(close.length);
        if (close.length <= p) return out;
        double gain = 0, loss = 0;
        for (int i = 1; i <= p; i++) {
            double d = close[i] - close[i - 1];
            gain += Math.max(d, 0);
            loss += Math.max(-d, 0);
        }
        gain /= p;
        loss /= p;
        out[p] = rsiOf(gain, loss);
        for (int i = p + 1; i < close.length; i++) {
            double d = close[i] - close[i - 1];
            gain = (gain * (p - 1) + Math.max(d, 0)) / p;
            loss = (loss * (p - 1) + Math.max(-d, 0)) / p;
            out[i] = rsiOf(gain, loss);
        }
        return out;
    }

    private static double rsiOf(double gain, double loss) {
        if (loss == 0) return gain == 0 ? 50 : 100;
        return 100 - 100 / (1 + gain / loss);
    }

    /** Wilder's ATR; true range of the first bar is its high-low range. */
    public static double[] atr(double[] high, double[] low, double[] close, int p) {
        int n = close.length;
        double[] out = nan(n);
        if (n < p) return out;
        double[] tr = new double[n];
        for (int i = 0; i < n; i++) {
            double range = high[i] - low[i];
            tr[i] = i == 0 ? range : Math.max(range, Math.max(Math.abs(high[i] - close[i - 1]), Math.abs(low[i] - close[i - 1])));
        }
        double sum = 0;
        for (int i = 0; i < p; i++) sum += tr[i];
        out[p - 1] = sum / p;
        for (int i = p; i < n; i++) out[i] = (out[i - 1] * (p - 1) + tr[i]) / p;
        return out;
    }

    public static Macd macd(double[] close, int fast, int slow, int signal) {
        double[] f = ema(close, fast), s = ema(close, slow);
        double[] line = new double[close.length];
        for (int i = 0; i < close.length; i++) line[i] = f[i] - s[i];
        double[] sig = ema(line, signal);
        double[] hist = new double[close.length];
        for (int i = 0; i < close.length; i++) hist[i] = line[i] - sig[i];
        return new Macd(line, sig, hist);
    }

    /** Bollinger bands using the population standard deviation. */
    public static Bands bollinger(double[] close, int p, double k) {
        double[] mid = sma(close, p), up = nan(close.length), lo = nan(close.length);
        for (int i = p - 1; i < close.length; i++) {
            double var = 0;
            for (int j = i - p + 1; j <= i; j++) var += (close[j] - mid[i]) * (close[j] - mid[i]);
            double sd = Math.sqrt(var / p);
            up[i] = mid[i] + k * sd;
            lo[i] = mid[i] - k * sd;
        }
        return new Bands(up, mid, lo);
    }

    public static double last(double[] x) {
        return x.length == 0 ? Double.NaN : x[x.length - 1];
    }

    private static double[] nan(int n) {
        double[] a = new double[n];
        Arrays.fill(a, Double.NaN);
        return a;
    }
}
