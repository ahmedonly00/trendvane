package com.trendvane.technical;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Support/resistance from clustered swing prices. */
public final class Levels {

    /** price is the cluster mean; low and high bound the swing prices in the cluster (the zone). */
    public record Level(double price, int touches, int lastIndex, double low, double high) {
    }

    public record SupportResistance(List<Level> supports, List<Level> resistances) {
    }

    private Levels() {
    }

    /**
     * Greedy clustering: swings within {@code tolerance} of the running cluster mean merge.
     * Returns up to {@code max} nearest levels below (supports, nearest first) and above (resistances) {@code price}.
     */
    public static SupportResistance around(List<Swings.Swing> swings, double price, double tolerance, int max) {
        List<Swings.Swing> sorted = swings.stream().sorted(Comparator.comparingDouble(Swings.Swing::price)).toList();
        List<Level> levels = new ArrayList<>();
        double sum = 0, low = 0, high = 0;
        int count = 0, last = -1;
        for (Swings.Swing s : sorted) {
            if (count > 0 && s.price() - sum / count > tolerance) {
                levels.add(new Level(sum / count, count, last, low, high));
                sum = 0;
                count = 0;
                last = -1;
            }
            if (count == 0) low = s.price();
            high = s.price(); // sorted ascending
            sum += s.price();
            count++;
            last = Math.max(last, s.index());
        }
        if (count > 0) levels.add(new Level(sum / count, count, last, low, high));

        List<Level> sup = levels.stream().filter(l -> l.price() < price)
            .sorted(Comparator.comparingDouble(l -> price - l.price())).limit(max).toList();
        List<Level> res = levels.stream().filter(l -> l.price() > price)
            .sorted(Comparator.comparingDouble(l -> l.price() - price)).limit(max).toList();
        return new SupportResistance(sup, res);
    }
}
