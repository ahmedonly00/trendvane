package com.trendvane.marketdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import com.trendvane.IntegrationTest;
import com.trendvane.instrument.Instrument;
import com.trendvane.instrument.InstrumentService;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

/** Talks to a local fake of the Twelve Data REST API; response shapes follow the vendor's documented examples. */
@IntegrationTest
class TwelveDataProviderTest {

    @Autowired StringRedisTemplate redis;
    @Autowired InstrumentService instruments;
    @Autowired CandleStore store;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    HttpServer server;
    final Map<String, String> responses = new ConcurrentHashMap<>();
    final Map<String, String> lastQuery = new ConcurrentHashMap<>();
    TwelveDataProvider provider;

    @BeforeEach
    void start() throws Exception {
        var keys = redis.keys("md:td:*");
        if (keys != null && !keys.isEmpty()) redis.delete(keys);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            lastQuery.put(ex.getRequestURI().getPath(), ex.getRequestURI().getQuery());
            byte[] b = responses.getOrDefault(ex.getRequestURI().getPath(), "{}").getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            ex.sendResponseHeaders(200, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        server.start();
        provider = new TwelveDataProvider("http://127.0.0.1:" + server.getAddress().getPort(), "test-key", redis);
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void forexIsServedByTwelveDataAfterMigration() {
        Instrument eur = instruments.require("EURUSD");
        assertThat(eur.provider()).isEqualTo("TWELVEDATA");
        assertThat(eur.providerSymbol()).isEqualTo("EUR/USD");
        assertThat(instruments.require("USDJPY").providerSymbol()).isEqualTo("USD/JPY");
        assertThat(instruments.require("XAUUSD").providerSymbol()).isEqualTo("XAU/USD");
        assertThat(instruments.require("NAS100").provider()).isEqualTo("OANDA"); // indices need a paid plan: stay unavailable
    }

    @Test
    void parsesCandlesInOrderAndMarksTheFormingBar() {
        responses.put("/time_series", """
            {"meta":{"symbol":"EUR/USD","interval":"1h","currency_base":"Euro","currency_quote":"US Dollar","type":"Physical Currency"},
             "values":[
              {"datetime":"2026-12-17 13:00:00","open":"1.05010","high":"1.05100","low":"1.04950","close":"1.05080"},
              {"datetime":"2099-01-01 00:00:00","open":"1.05080","high":"1.05120","low":"1.05040","close":"1.05090"}],
             "status":"ok"}""");
        List<Candle> c = provider.candles(instruments.require("EURUSD"), Timeframe.H1, 300);

        assertThat(c).hasSize(2);
        assertThat(c.getFirst().openTime()).isEqualTo(Instant.parse("2026-12-17T13:00:00Z"));
        assertThat(c.getFirst().close()).isEqualByComparingTo("1.05080");
        assertThat(c.getFirst().volume()).isEqualByComparingTo("0"); // forex has no volume
        assertThat(c.getFirst().complete()).isTrue();
        assertThat(c.getLast().complete()).isFalse();
        assertThat(lastQuery.get("/time_series")).contains("symbol=EUR/USD", "interval=1h", "timezone=UTC", "order=asc", "apikey=test-key");
    }

    @Test
    void deeperRequestRefetchesEvenWhileAShallowSyncIsFresh() {
        // Regression: the quote's 2-bar day-change lookup used to block the analysis's 300-bar daily fetch for 5 minutes.
        jdbc.update("delete from candles where symbol = 'USDJPY' and timeframe = 'D1'");
        redis.delete("md:sync:USDJPY:D1");
        responses.put("/time_series", """
            {"values":[{"datetime":"2026-12-16","open":"1","high":"2","low":"0.5","close":"1.5"}],"status":"ok"}""");
        MarketDataService market = new MarketDataService(instruments, List.of(provider), store, redis);

        market.series("USDJPY", Timeframe.D1, 2);
        assertThat(lastQuery.get("/time_series")).contains("outputsize=2");
        lastQuery.clear();
        market.series("USDJPY", Timeframe.D1, 2);
        assertThat(lastQuery).doesNotContainKey("/time_series"); // same depth: served from the store
        market.series("USDJPY", Timeframe.D1, 300);
        assertThat(lastQuery.get("/time_series")).contains("outputsize=300");
        lastQuery.clear();
        market.series("USDJPY", Timeframe.D1, 2);
        assertThat(lastQuery).doesNotContainKey("/time_series"); // shallower than what was fetched
    }

    @Test
    void dailyBarsUseDateOnlyTimes() {
        responses.put("/time_series", """
            {"values":[{"datetime":"2026-12-16","open":"1","high":"2","low":"0.5","close":"1.5"}],"status":"ok"}""");
        assertThat(provider.candles(instruments.require("EURUSD"), Timeframe.D1, 5).getFirst().openTime())
            .isEqualTo(Instant.parse("2026-12-16T00:00:00Z"));
        assertThat(lastQuery.get("/time_series")).contains("interval=1day");
    }

    @Test
    void quoteDerivesBidAskFromSimulatedSpreadAndFlagsIt() {
        long ts = Instant.now().getEpochSecond() - 30;
        responses.put("/quote", """
            {"symbol":"EUR/USD","close":"1.05080","timestamp":%d,"is_market_open":true}""".formatted(ts));
        Quote q = provider.quote(instruments.require("EURUSD"));

        assertThat(q.spreadSimulated()).isTrue();
        assertThat(q.source()).isEqualTo("TWELVEDATA");
        assertThat(q.spread()).isEqualByComparingTo("0.0001"); // 1 pip
        assertThat(q.mid()).isEqualByComparingTo("1.05080");
        assertThat(q.asOf()).isBeforeOrEqualTo(Instant.now());
    }

    @Test
    void lastQuoteTimeIsUsedAsIs() {
        long lastQuote = Instant.now().getEpochSecond() - 50;
        responses.put("/quote", """
            {"close":"1.05","timestamp":%d,"last_quote_at":%d}""".formatted(lastQuote - 120, lastQuote));
        assertThat(provider.quote(instruments.require("EURUSD")).asOf()).isEqualTo(Instant.ofEpochSecond(lastQuote));
    }

    @Test
    void closedMarketQuoteKeepsItsOldTimestamp() {
        long friday = Instant.parse("2026-12-11T21:58:00Z").getEpochSecond();
        responses.put("/quote", """
            {"close":"1.05","timestamp":%d,"is_market_open":false}""".formatted(friday));
        assertThat(provider.quote(instruments.require("EURUSD")).asOf()).isEqualTo(Instant.parse("2026-12-11T21:59:00Z"));
    }

    @Test
    void vendorErrorBodyFailsSafelyWithoutLeakingTheKey() {
        responses.put("/quote", """
            {"code":429,"message":"You have run out of API credits for the current minute.","status":"error"}""");
        assertThatThrownBy(() -> provider.quote(instruments.require("EURUSD")))
            .isInstanceOf(ProviderException.class)
            .hasMessageContaining("429")
            .hasMessageNotContaining("test-key");
    }

    @Test
    void requestBudgetStopsAtThePlanLimit() {
        for (int i = 0; i < TwelveDataProvider.PER_MINUTE; i++) provider.acquire();
        assertThatThrownBy(provider::acquire).isInstanceOf(ProviderException.class).hasMessageContaining("budget");
    }

    @Test
    void budgetIsARollingMinuteNotACalendarMinute() {
        Instant t = Instant.parse("2027-01-01T12:00:59Z");
        for (int i = 0; i < TwelveDataProvider.PER_MINUTE; i++) provider.acquire(t);
        // a calendar-minute counter would start again at 12:01:00 and let 8 more through
        assertThatThrownBy(() -> provider.acquire(t.plusSeconds(2))).isInstanceOf(ProviderException.class);
        provider.acquire(t.plusSeconds(61)); // the first 8 have left the window
        assertThat(provider.details()).containsEntry("perMinuteLimit", TwelveDataProvider.PER_MINUTE);
    }

    @Test
    void unconfiguredProviderNeverCallsTheVendor() {
        var off = new TwelveDataProvider("http://127.0.0.1:" + server.getAddress().getPort(), "", redis);
        assertThat(off.isConfigured()).isFalse();
        assertThatThrownBy(() -> off.quote(instruments.require("EURUSD"))).isInstanceOf(ProviderException.class);
        assertThat(lastQuery).isEmpty();
    }

    @Test
    void spreadPerAssetClass() {
        assertThat(TwelveDataProvider.simulatedSpread(instruments.require("USDJPY"))).isEqualByComparingTo(new BigDecimal("0.01"));
        assertThat(TwelveDataProvider.simulatedSpread(instruments.require("XAUUSD"))).isEqualByComparingTo(new BigDecimal("0.30"));
    }
}
