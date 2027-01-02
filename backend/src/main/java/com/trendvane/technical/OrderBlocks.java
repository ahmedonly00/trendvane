package com.trendvane.technical;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Order blocks, by one fixed rule. A bullish block is the last down-closing candle before the rally whose close first
 * breaks a confirmed swing high; a bearish block is the last up-closing candle before the drop whose close first breaks
 * a confirmed swing low. The block spans that candle's low to high. It stays open until a later candle closes through
 * it (below a bullish block's low, above a bearish block's high).
 */
public final class OrderBlocks {

    public enum Type { BULLISH, BEARISH }

    public record Block(Type type, double low, double high, int index) {
    }

    private OrderBlocks() {
    }

    /** Open blocks from swings in the last {@code lookback} bars, oldest first. */
    public static List<Block> open(double[] open, double[] high, double[] low, double[] close, List<Swings.Swing> swings,
                                   int lookback) {
        Map<Integer, Block> found = new TreeMap<>(); // keyed by candle: two swings broken by one move give one block
        int from = close.length - lookback;
        for (Swings.Swing s : swings) {
            if (s.index() < from) continue;
            boolean up = s.type() == Swings.Type.HIGH;
            int b = s.index() + 1;
            while (b < close.length && (up ? close[b] <= s.price() : close[b] >= s.price())) b++;
            if (b >= close.length) continue; // not broken yet
            int k = b - 1;
            while (k > s.index() && (up ? close[k] >= open[k] : close[k] <= open[k])) k--;
            if (k == s.index()) continue; // no opposite candle between the swing and the break
            found.putIfAbsent(k, new Block(up ? Type.BULLISH : Type.BEARISH, low[k], high[k], k));
        }
        List<Block> out = new ArrayList<>();
        for (Block blk : found.values()) {
            boolean broken = false;
            for (int j = blk.index() + 1; j < close.length && !broken; j++) {
                broken = blk.type() == Type.BULLISH ? close[j] < blk.low() : close[j] > blk.high();
            }
            if (!broken) out.add(blk);
        }
        return out;
    }
}
