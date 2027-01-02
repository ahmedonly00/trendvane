package com.trendvane.technical;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class OrderBlocksTest {

    //                     bar: 0     1     2     3     4     5     6     7     8
    static final double[] O = {10, 10.5, 11.5, 12, 11.2, 10.8, 12.4, 13.8, 14};
    static final double[] H = {11, 12, 13, 12.2, 11.5, 12.5, 14, 14.2, 14};
    static final double[] L = {9, 10, 11, 11, 10.5, 10.7, 12.3, 13, 9.5};
    static final double[] C = {10.5, 11.5, 12, 11.2, 10.8, 12.4, 13.8, 14, 10};
    // swing high at 2 (13) and swing low at 4 (10.5)
    static final List<Swings.Swing> SWINGS = List.of(new Swings.Swing(2, 13, Swings.Type.HIGH), new Swings.Swing(4, 10.5, Swings.Type.LOW));

    private static double[] first(double[] a, int n) {
        return Arrays.copyOf(a, n);
    }

    @Test
    void lastDownCandleBeforeTheBreakOfASwingHighIsABullishBlock() {
        // bar 6 closes at 13.8, above the swing high 13; the last down-closing candle before it is bar 4 (10.5 to 11.5).
        // The swing low at 4 is never closed below in bars 0..7, so it gives no block.
        var blocks = OrderBlocks.open(first(O, 8), first(H, 8), first(L, 8), first(C, 8), SWINGS, 100);
        assertThat(blocks).containsExactly(new OrderBlocks.Block(OrderBlocks.Type.BULLISH, 10.5, 11.5, 4));
    }

    @Test
    void aCloseThroughTheBlockRemovesItAndABreakDownMakesABearishBlock() {
        // bar 8 closes at 10, below the bullish block's low 10.5 (gone) and below the swing low 10.5: the last
        // up-closing candle before it, bar 7 (13 to 14.2), becomes a bearish block
        var blocks = OrderBlocks.open(O, H, L, C, SWINGS, 100);
        assertThat(blocks).containsExactly(new OrderBlocks.Block(OrderBlocks.Type.BEARISH, 13, 14.2, 7));
        assertThat(OrderBlocks.open(O, H, L, C, SWINGS, 3)).isEmpty(); // both swings are before the last 3 bars
    }
}
