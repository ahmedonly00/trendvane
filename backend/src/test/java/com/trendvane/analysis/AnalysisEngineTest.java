package com.trendvane.analysis;

import static com.trendvane.analysis.Fixtures.BTC;
import static org.assertj.core.api.Assertions.assertThat;

import com.trendvane.marketdata.Candle;
import com.trendvane.marketdata.Quote;
import com.trendvane.marketdata.Timeframe;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AnalysisEngineTest {

    private static AnalysisEngine.Result run(List<Candle> bars, Quote q) {
        return AnalysisEngine.evaluate(BTC, Timeframe.H1, Timeframe.H4, bars, bars, q, Instant.now(), true);
    }

    @SuppressWarnings("unchecked")
    private static String bias(AnalysisEngine.Result r) {
        return ((Map<String, String>) r.facts().get("trend")).get("timeframeBias");
    }

    @Test
    void trendsAndRangesAreClassified() {
        List<Candle> up = Fixtures.hourly(300, Fixtures.UP);
        assertThat(bias(run(up, Fixtures.quote(up.getLast().close().doubleValue())))).isEqualTo("BULLISH");
        List<Candle> down = Fixtures.hourly(300, Fixtures.DOWN);
        assertThat(bias(run(down, Fixtures.quote(down.getLast().close().doubleValue())))).isEqualTo("BEARISH");
        List<Candle> range = Fixtures.hourly(300, Fixtures.RANGE);
        AnalysisEngine.Result r = run(range, Fixtures.quote(100));
        assertThat(r.status()).isEqualTo(AnalysisEngine.Status.NO_TRADE);
        assertThat(r.noTradeReasons()).contains("RANGE_NO_EDGE");
        assertThat(r.facts()).containsKey("scenarios"); // scenarios exist even with no trade
    }

    @Test
    void closedMarketNeverProducesASetup() {
        List<Candle> up = Fixtures.hourly(300, Fixtures.UP);
        AnalysisEngine.Result r = AnalysisEngine.evaluate(BTC, Timeframe.H1, Timeframe.H4, up, up,
            Fixtures.quote(up.getLast().close().doubleValue()), Instant.now(), false);
        assertThat(r.status()).isEqualTo(AnalysisEngine.Status.NO_TRADE);
        assertThat(r.noTradeReasons()).contains("MARKET_CLOSED");
        assertThat(r.facts()).containsKey("noTradeReasons");
    }

    @Test
    void badDataNeverProducesASetup() {
        List<Candle> up = Fixtures.hourly(300, Fixtures.UP);
        double px = up.getLast().close().doubleValue();
        AnalysisEngine.Result shortSeries = run(up.subList(150, 300), Fixtures.quote(px));
        assertThat(shortSeries.noTradeReasons()).containsExactly("INSUFFICIENT_HISTORY");
        assertThat(shortSeries.facts()).containsEntry("noTradeReasons", List.of("INSUFFICIENT_HISTORY")); // the screen and the AI read the reason from facts
        Quote old = new Quote("BTCUSD", Fixtures.bd(px), Fixtures.bd(px + 0.1), Instant.now().minusSeconds(120), "BINANCE");
        AnalysisEngine.Result stale = run(up, old);
        assertThat(stale.status()).isEqualTo(AnalysisEngine.Status.NO_TRADE);
        assertThat(stale.noTradeReasons()).contains("QUOTE_STALE");
        assertThat(run(up, null).noTradeReasons()).contains("QUOTE_STALE");
        List<Candle> shifted = up.stream().map(c -> new Candle(c.openTime().minusSeconds(86_400), c.open(), c.high(), c.low(),
            c.close(), c.volume(), true)).toList();
        assertThat(run(shifted, Fixtures.quote(px)).noTradeReasons()).contains("DATA_STALE");
    }

    @Test
    void everySetupFoundObeysItsRules() {
        List<Candle> up = Fixtures.hourly(300, Fixtures.UP);
        double last = up.getLast().close().doubleValue();
        int setups = 0;
        for (double px = last - 6; px <= last + 6; px += 0.1) {
            AnalysisEngine.Result r = run(up, Fixtures.quote(px));
            if (r.status() != AnalysisEngine.Status.SETUP) {
                assertThat(r.setup()).isNull();
                assertThat(r.noTradeReasons()).isNotEmpty();
                continue;
            }
            setups++;
            AnalysisEngine.Setup s = r.setup();
            assertThat(s.direction()).isEqualTo("BUY");
            assertThat(s.stopLoss()).isLessThan(s.entry());
            assertThat(s.takeProfit1()).isGreaterThan(s.entry());
            assertThat(s.riskReward().doubleValue()).isGreaterThanOrEqualTo(1.5);
            assertThat(s.confluenceScore()).isBetween(25, 100);
            assertThat(r.noTradeReasons()).isEmpty();
        }
        assertThat(setups).as("an uptrend pullback should produce at least one setup").isPositive();
    }
}
