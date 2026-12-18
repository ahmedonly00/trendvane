package com.trendvane.technical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

class IndicatorsTest {

    private static final double EPS = 1e-9;

    @Test
    void smaAndEmaMatchHandCalculation() {
        double[] x = {1, 2, 3, 4, 5, 6};
        assertThat(Indicators.sma(x, 3)[2]).isCloseTo(2, within(EPS));
        assertThat(Indicators.sma(x, 3)[5]).isCloseTo(5, within(EPS));
        assertThat(Double.isNaN(Indicators.sma(x, 3)[1])).isTrue();
        // EMA(3): seed SMA=2 at i=2, k=0.5 -> 3, 4, 5
        double[] e = Indicators.ema(x, 3);
        assertThat(Double.isNaN(e[1])).isTrue();
        assertThat(new double[] {e[2], e[3], e[4], e[5]}).containsExactly(new double[] {2, 3, 4, 5}, within(EPS));
    }

    @Test
    void rsiMatchesWilderHandCalculation() {
        // changes +1,-1,+1,+1 ; period 2 -> 50, 75, 87.5
        double[] r = Indicators.rsi(new double[] {1, 2, 1, 2, 3}, 2);
        assertThat(Double.isNaN(r[1])).isTrue();
        assertThat(new double[] {r[2], r[3], r[4]}).containsExactly(new double[] {50, 75, 87.5}, within(EPS));
        double[] up = new double[30];
        for (int i = 0; i < 30; i++) up[i] = i;
        assertThat(Indicators.last(Indicators.rsi(up, 14))).isEqualTo(100);
    }

    @Test
    void atrOfConstantRangeEqualsRangeAndHandlesGaps() {
        int n = 20;
        double[] h = new double[n], l = new double[n], c = new double[n];
        for (int i = 0; i < n; i++) { h[i] = 11; l[i] = 9; c[i] = 10; }
        assertThat(Indicators.last(Indicators.atr(h, l, c, 14))).isCloseTo(2, within(EPS));
        // gap: previous close 10, next bar 14..13 -> TR = 4 (|14-10|), not 1
        double[] h2 = {11, 14}, l2 = {9, 13}, c2 = {10, 13.5};
        assertThat(Indicators.atr(h2, l2, c2, 2)[1]).isCloseTo((2 + 4) / 2.0, within(EPS));
    }

    @Test
    void bollingerAndMacdBehaveOnKnownSeries() {
        double[] flat = new double[40];
        Arrays.fill(flat, 5);
        Indicators.Bands b = Indicators.bollinger(flat, 20, 2);
        assertThat(Indicators.last(b.upper())).isCloseTo(5, within(EPS));
        assertThat(Indicators.last(b.lower())).isCloseTo(5, within(EPS));
        // population sd of {1,2,3,4} = sqrt(1.25)
        Indicators.Bands b2 = Indicators.bollinger(new double[] {1, 2, 3, 4}, 4, 2);
        assertThat(b2.upper()[3]).isCloseTo(2.5 + 2 * Math.sqrt(1.25), within(EPS));
        Indicators.Macd m = Indicators.macd(flat, 12, 26, 9);
        assertThat(Indicators.last(m.line())).isCloseTo(0, within(EPS));
        assertThat(Indicators.last(m.histogram())).isCloseTo(0, within(EPS));
    }

    @Test
    void shortSeriesReturnNaNInsteadOfFailing() {
        assertThat(Double.isNaN(Indicators.last(Indicators.ema(new double[] {1, 2}, 20)))).isTrue();
        assertThat(Double.isNaN(Indicators.last(Indicators.rsi(new double[] {1, 2}, 14)))).isTrue();
        assertThat(Indicators.atr(new double[0], new double[0], new double[0], 14)).isEmpty();
    }
}
