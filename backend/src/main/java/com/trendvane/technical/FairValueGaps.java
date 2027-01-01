package com.trendvane.technical;

import java.util.ArrayList;
import java.util.List;

/**
 * Three-bar price gaps not yet traded back through. A bullish gap at bar i is the range between high[i-2] and low[i]
 * when low[i] > high[i-2]; a bearish gap is between high[i] and low[i-2] when high[i] < low[i-2]. Later bars that
 * trade into a gap shrink it; one that crosses it completely fills it and it is dropped.
 */
public final class FairValueGaps {

    public enum Type { BULLISH, BEARISH }

    public record Gap(Type type, double low, double high, int index) {
    }

    private FairValueGaps() {
    }

    /** Open gaps formed in the last {@code lookback} bars and at least {@code minSize} tall, oldest first. */
    public static List<Gap> open(double[] high, double[] low, int lookback, double minSize) {
        List<Gap> out = new ArrayList<>();
        for (int i = Math.max(2, high.length - lookback); i < high.length; i++) {
            if (low[i] > high[i - 2]) {
                double bottom = high[i - 2], top = low[i];
                for (int j = i + 1; j < high.length && top > bottom; j++) top = Math.min(top, low[j]);
                if (top - bottom >= minSize) out.add(new Gap(Type.BULLISH, bottom, top, i));
            } else if (high[i] < low[i - 2]) {
                double bottom = high[i], top = low[i - 2];
                for (int j = i + 1; j < high.length && bottom < top; j++) bottom = Math.max(bottom, high[j]);
                if (top - bottom >= minSize) out.add(new Gap(Type.BEARISH, bottom, top, i));
            }
        }
        return out;
    }
}
