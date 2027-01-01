package com.trendvane.technical;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class FairValueGapsTest {

    @Test
    void openGapsShrinkWhenRevisitedAndFilledOnesAreDropped() {
        //            bar:  0   1   2   3     4     5     6
        double[] high = {10, 12, 15, 16, 15.5, 14.8, 11};
        double[] low = {9, 11, 13, 14.5, 14, 14.2, 9.5};
        // bar 2: low 13 > high[0] 10 -> bullish gap 10..13; bar 6 trades down to 9.5 -> filled, dropped
        // bar 3: low 14.5 > high[1] 12 -> bullish gap 12..14.5; also filled by bar 6
        // bars 4 and 5 overlap their neighbours: no gap
        // bar 6: high 11 < low[4] 14 -> bearish gap 11..14, nothing after it -> open
        List<FairValueGaps.Gap> gaps = FairValueGaps.open(high, low, 100, 0.1);
        assertThat(gaps).containsExactly(new FairValueGaps.Gap(FairValueGaps.Type.BEARISH, 11, 14, 6));
    }

    @Test
    void partlyRevisitedGapKeepsTheUntouchedPartAndSmallGapsAreIgnored() {
        double[] high = {10, 11, 14, 14};
        double[] low = {9, 10, 12, 11};
        // bar 2: gap 10..12; bar 3 dips to 11 -> 10..11 remains
        assertThat(FairValueGaps.open(high, low, 100, 0.5)).containsExactly(new FairValueGaps.Gap(FairValueGaps.Type.BULLISH, 10, 11, 2));
        assertThat(FairValueGaps.open(high, low, 100, 1.5)).isEmpty();
        assertThat(FairValueGaps.open(high, low, 1, 0.5)).isEmpty(); // bar 2 is outside a 1-bar lookback
    }
}
