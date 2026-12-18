package com.trendvane.technical;

import java.util.ArrayList;
import java.util.List;

/** Fractal swing points: a bar whose high (low) is the extreme of {@code window} bars on each side. */
public final class Swings {

    public enum Type { HIGH, LOW }

    public record Swing(int index, double price, Type type) {
    }

    private Swings() {
    }

    /** Only confirmed swings: the last {@code window} bars can never qualify (no look-ahead). */
    public static List<Swing> detect(double[] high, double[] low, int window) {
        List<Swing> out = new ArrayList<>();
        for (int i = window; i < high.length - window; i++) {
            boolean isHigh = true, isLow = true;
            for (int j = i - window; j <= i + window && (isHigh || isLow); j++) {
                if (j == i) continue;
                // ties: earlier equal bar wins, so a flat top yields one swing
                if (j < i ? high[j] >= high[i] : high[j] > high[i]) isHigh = false;
                if (j < i ? low[j] <= low[i] : low[j] < low[i]) isLow = false;
            }
            if (isHigh) out.add(new Swing(i, high[i], Type.HIGH));
            if (isLow) out.add(new Swing(i, low[i], Type.LOW));
        }
        return out;
    }
}
