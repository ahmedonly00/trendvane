package com.trendvane.backtest;

import static org.assertj.core.api.Assertions.assertThat;

import com.trendvane.instrument.Instrument;
import com.trendvane.marketdata.Candle;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * Hand-computed fixture: 20 flat bars (100, range 2, so ATR(14) = 2 exactly), then a bar that closes at 101.9, above
 * 101.5 with range 2 (ATR stays 2). Costs: spread 0.2 (half 0.1), slippage 0.1, commission 1 per lot.
 * Long entry at bar 21's open: 102 + 0.1 + 0.1 = 102.2; stop 102.2 - 2 = 100.2; target 102.2 + 2 x 2 = 106.2.
 * Size: 1% of 10,000 = 100 USD at 2 USD per lot = 50 lots.
 */
class BacktestEngineTest {

    static final Instrument COIN = new Instrument("BTCUSD", "CRYPTO", "Test coin", new BigDecimal("0.01"), 2, BigDecimal.ONE,
        new BigDecimal("0.01"), new BigDecimal("0.01"), new BigDecimal("100"), "USD", "BINANCE", "BTCUSDT", true);
    static final BacktestEngine.Costs COSTS = new BacktestEngine.Costs(new BigDecimal("0.2"), new BigDecimal("0.1"), BigDecimal.ONE);
    static final Instant T0 = Instant.parse("2026-11-02T00:00:00Z");

    static StrategyDefinition.Condition c(String l, String op, String r) {
        return new StrategyDefinition.Condition(l, op, r);
    }

    static StrategyDefinition def(List<StrategyDefinition.Condition> longs, List<StrategyDefinition.Condition> shorts) {
        return new StrategyDefinition("H1", longs, shorts, new StrategyDefinition.StopLoss(BigDecimal.ONE),
            new StrategyDefinition.TakeProfit(BigDecimal.TWO), BigDecimal.ONE);
    }

    static final StrategyDefinition LONG = def(List.of(c("close", "crossesAbove", "101.5")), List.of());

    static Candle bar(int i, double o, double h, double l, double c) {
        return new Candle(T0.plus(i, ChronoUnit.HOURS), bd(o), bd(h), bd(l), bd(c), BigDecimal.ONE, true);
    }

    static BigDecimal bd(double v) {
        return BigDecimal.valueOf(v);
    }

    /** 20 flat bars, the signal bar (20), then the given bars from 21 on. */
    static List<Candle> series(double[]... tail) {
        List<Candle> b = new ArrayList<>();
        for (int i = 0; i < 20; i++) b.add(bar(i, 100, 101, 99, 100));
        b.add(bar(20, 100, 102, 100, 101.9));
        for (double[] t : tail) b.add(bar(b.size(), t[0], t[1], t[2], t[3]));
        return b;
    }

    @Test
    void handComputedLongHitsItsTarget() {
        // bar 21 stays between stop and target; bar 22 reaches 106.2 -> exit fill 106.2 - 0.1 - 0.1 = 106.0
        BacktestEngine.Result r = BacktestEngine.run(COIN, LONG, series(new double[] {102, 103, 101.5, 102.5},
            new double[] {102.5, 106.5, 102, 106}), COSTS);
        assertThat(r.trades()).hasSize(1);
        BacktestEngine.Trade t = r.trades().getFirst();
        assertThat(t.side()).isEqualTo("BUY");
        assertThat(t.entryTime()).isEqualTo(T0.plus(21, ChronoUnit.HOURS)); // next bar's open, never the signal bar
        assertThat(t.entryPrice()).isEqualTo("102.20");
        assertThat(t.stopLoss()).isEqualTo("100.20");
        assertThat(t.takeProfit()).isEqualTo("106.20");
        assertThat(t.volume()).isEqualTo("50");
        assertThat(t.exitReason()).isEqualTo("TAKE_PROFIT");
        assertThat(t.exitPrice()).isEqualTo("106.00");
        assertThat(t.pnl()).isEqualTo("140.00");             // 3.8 x 50 - 50 commission
        assertThat(t.rMultiple()).isEqualTo("1.40");          // 140 / 100 risked
        BacktestEngine.Metrics m = r.metrics();
        assertThat(m.netPnl()).isEqualTo("140.00");
        assertThat(m.endingBalance()).isEqualTo("10140.00");
        assertThat(m.returnPct()).isEqualTo("1.40");
        assertThat(m.winRatePct()).isEqualTo("100.0");
        assertThat(m.profitFactor()).isNull();                // no losing trade
        assertThat(m.commission()).isEqualTo("50.00");
        assertThat(m.warnings()).anyMatch(w -> w.startsWith("Only 1 trades"));
        assertThat(r.equity()).extracting(BacktestEngine.EquityPoint::balance).containsExactly("10000.00", "10140.00");
    }

    @Test
    void stopCountsFirstWhenABarTouchesBoth() {
        // bar 22 touches 100.0 (below the 100.2 stop) and 106.5 (above the target): assume the stop
        BacktestEngine.Result r = BacktestEngine.run(COIN, LONG, series(new double[] {102, 103, 101.5, 102.5},
            new double[] {102.5, 106.5, 100, 104}), COSTS);
        BacktestEngine.Trade t = r.trades().getFirst();
        assertThat(t.exitReason()).isEqualTo("STOP_LOSS");
        assertThat(t.exitPrice()).isEqualTo("100.00");        // 100.2 - 0.1 - 0.1
        assertThat(t.pnl()).isEqualTo("-160.00");             // -2.2 x 50 - 50
        assertThat(r.metrics().maxDrawdownPct()).isEqualTo("1.60");
        assertThat(r.metrics().profitFactor()).isEqualTo("0.00"); // 0 won / 160 lost
    }

    @Test
    void aGapThroughTheStopFillsAtTheOpen() {
        BacktestEngine.Result r = BacktestEngine.run(COIN, LONG, series(new double[] {102, 103, 101.5, 102.5},
            new double[] {99, 99.5, 98.5, 99}), COSTS);
        BacktestEngine.Trade t = r.trades().getFirst();
        assertThat(t.exitReason()).isEqualTo("STOP_LOSS");
        assertThat(t.exitPrice()).isEqualTo("98.80");         // open 99 - 0.2, worse than the stop
        assertThat(t.pnl()).isEqualTo("-220.00");
    }

    @Test
    void shortSideMirrorsTheLong() {
        StrategyDefinition sell = def(List.of(), List.of(c("close", "crossesBelow", "98.5")));
        List<Candle> b = new ArrayList<>();
        for (int i = 0; i < 20; i++) b.add(bar(i, 100, 101, 99, 100));
        b.add(bar(20, 100, 100, 98, 98.1));
        b.add(bar(21, 98, 98.5, 97, 97.5));    // entry 98 - 0.2 = 97.8; stop 99.8; target 93.8
        b.add(bar(22, 97.5, 98, 93.5, 94));    // target -> fill 93.8 + 0.2 = 94.0
        BacktestEngine.Trade t = BacktestEngine.run(COIN, sell, b, COSTS).trades().getFirst();
        assertThat(t.side()).isEqualTo("SELL");
        assertThat(t.entryPrice()).isEqualTo("97.80");
        assertThat(t.exitPrice()).isEqualTo("94.00");
        assertThat(t.pnl()).isEqualTo("140.00");
    }

    @Test
    void entryNeverUsesTheNextBarsData() {
        // The signal is decided on bar 20's close. Whatever bar 21 looks like, the entry is at its open...
        for (double close21 : new double[] {90, 101, 120}) {
            BacktestEngine.Result r = BacktestEngine.run(COIN, LONG, series(new double[] {102, Math.max(102, close21),
                Math.min(101.9, close21), close21}), COSTS);
            assertThat(r.trades()).hasSize(1);
            assertThat(r.trades().getFirst().entryTime()).isEqualTo(T0.plus(21, ChronoUnit.HOURS));
            assertThat(r.trades().getFirst().entryPrice()).isEqualTo("102.20");
        }
        // ...and with no bar after the signal bar there is nothing to fill on.
        assertThat(BacktestEngine.run(COIN, LONG, series(), COSTS).trades()).isEmpty();
        // Prefix property: trades that closed within the first k bars are identical when more bars follow.
        List<Candle> walk = randomWalk(1500, 7);
        StrategyDefinition cross = def(List.of(c("ema20", "crossesAbove", "ema50")), List.of(c("ema20", "crossesBelow", "ema50")));
        List<BacktestEngine.Trade> full = BacktestEngine.run(COIN, cross, walk, COSTS).trades();
        List<BacktestEngine.Trade> prefix = BacktestEngine.run(COIN, cross, walk.subList(0, 1000), COSTS).trades();
        Instant cut = walk.get(998).openTime();
        assertThat(prefix.stream().filter(t -> t.exitTime().isBefore(cut)).toList())
            .isEqualTo(full.stream().filter(t -> t.exitTime().isBefore(cut)).toList());
    }

    @Test
    void openPositionClosesAtTheEndOfTheData() {
        BacktestEngine.Trade t = BacktestEngine.run(COIN, LONG, series(new double[] {102, 103, 101.5, 102.5}), COSTS)
            .trades().getFirst();
        assertThat(t.exitReason()).isEqualTo("END_OF_DATA");
        assertThat(t.exitPrice()).isEqualTo("102.30");        // close 102.5 - 0.2
    }

    @Test
    void bothSidesAtOnceMeansNoTradeAndTinyRiskIsSkipped() {
        StrategyDefinition both = def(List.of(c("close", "gt", "0")), List.of(c("close", "gt", "0")));
        assertThat(BacktestEngine.run(COIN, both, series(new double[] {102, 103, 101.5, 102.5}), COSTS).trades()).isEmpty();

        Instrument bigLots = new Instrument("BTCUSD", "CRYPTO", "Test", new BigDecimal("0.01"), 2, BigDecimal.ONE,
            BigDecimal.ONE, BigDecimal.ONE, new BigDecimal("100"), "USD", "BINANCE", "BTCUSDT", true);
        StrategyDefinition tiny = new StrategyDefinition("H1", LONG.entryLong(), List.of(), LONG.stopLoss(), LONG.takeProfit(),
            new BigDecimal("0.01")); // 1 USD at risk, 2 USD per lot: below the 1-lot minimum
        BacktestEngine.Result r = BacktestEngine.run(bigLots, tiny, series(new double[] {102, 103, 101.5, 102.5}), COSTS);
        assertThat(r.trades()).isEmpty();
        assertThat(r.metrics().skippedSignals()).isEqualTo(1);
        assertThat(r.metrics().warnings()).anyMatch(w -> w.contains("skipped"));
    }

    @Test
    void usdBasePairsConvertAtTheFillPrice() {
        Instrument usdjpy = new Instrument("USDJPY", "FX", "USD/JPY", new BigDecimal("0.01"), 3, new BigDecimal("100000"),
            new BigDecimal("0.01"), new BigDecimal("0.01"), new BigDecimal("50"), "JPY", "TWELVEDATA", "USD/JPY", true);
        assertThat(BacktestEngine.toUsd(usdjpy, 150)).isEqualTo(1 / 150.0);
        assertThat(BacktestEngine.supported(usdjpy)).isTrue();
    }

    @Test
    void fiveThousandBarsRunWellUnderASecond() {
        List<Candle> walk = randomWalk(5000, 3);
        StrategyDefinition cross = def(List.of(c("ema20", "crossesAbove", "ema50"), c("rsi14", "gt", "50")),
            List.of(c("ema20", "crossesBelow", "ema50")));
        long t = System.nanoTime();
        BacktestEngine.Result r = BacktestEngine.run(COIN, cross, walk, COSTS);
        assertThat((System.nanoTime() - t) / 1_000_000).isLessThan(1000);
        assertThat(r.metrics().bars()).isEqualTo(5000);
        assertThat(r.trades()).isNotEmpty();
    }

    static List<Candle> randomWalk(int n, long seed) {
        Random rnd = new Random(seed);
        List<Candle> out = new ArrayList<>();
        double p = 100;
        for (int i = 0; i < n; i++) {
            double o = p, c = Math.max(1, o + rnd.nextGaussian());
            double h = Math.max(o, c) + rnd.nextDouble() * 0.5, l = Math.min(o, c) - rnd.nextDouble() * 0.5;
            out.add(bar(i, round(o), round(h), round(l), round(c)));
            p = c;
        }
        return out;
    }

    static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }
}
