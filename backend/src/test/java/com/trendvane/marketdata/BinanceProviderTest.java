package com.trendvane.marketdata;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import com.trendvane.instrument.Instrument;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A local fake of /api/v3/klines holding 2,500 hourly bars; Binance returns at most 1,000 per request. */
class BinanceProviderTest {

    static final long H = 3_600_000L, T0 = 1_700_000_000_000L - 1_700_000_000_000L % H;
    static final int HISTORY = 2500;
    static final Instrument BTC = new Instrument("BTCUSD", "CRYPTO", "Bitcoin", new BigDecimal("0.01"), 2, BigDecimal.ONE,
        new BigDecimal("0.001"), new BigDecimal("0.001"), BigDecimal.TEN, "USD", "BINANCE", "BTCUSDT", true);

    HttpServer server;
    final List<Map<String, String>> requests = new ArrayList<>();
    BinanceProvider provider;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v3/klines", ex -> {
            Map<String, String> q = java.util.Arrays.stream(ex.getRequestURI().getRawQuery().split("&"))
                .map(kv -> kv.split("=", 2)).collect(Collectors.toMap(kv -> kv[0], kv -> URLDecoder.decode(kv[1], StandardCharsets.UTF_8)));
            requests.add(q);
            int limit = Math.min(Integer.parseInt(q.get("limit")), 1000);
            long end = q.containsKey("endTime") ? Long.parseLong(q.get("endTime")) : Long.MAX_VALUE;
            // the newest `limit` bars opening at or before endTime, oldest first
            List<String> rows = new ArrayList<>();
            for (int i = HISTORY - 1; i >= 0 && rows.size() < limit; i--) {
                long open = T0 + i * H;
                if (open <= end) rows.addFirst("[%d,\"%d\",\"%d\",\"%d\",\"%d\",\"1\",%d]".formatted(open, i, i + 1, i, i, open + H - 1));
            }
            byte[] b = ("[" + String.join(",", rows) + "]").getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.sendResponseHeaders(200, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        server.start();
        provider = new BinanceProvider("http://127.0.0.1:" + server.getAddress().getPort());
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void onePageWhenItFits() {
        List<Candle> c = provider.candles(BTC, Timeframe.H1, 300);
        assertThat(c).hasSize(300);
        assertThat(requests).hasSize(1);
        assertThat(requests.getFirst()).doesNotContainKey("endTime");
        assertThat(c.getLast().openTime().toEpochMilli()).isEqualTo(T0 + (HISTORY - 1) * H);
    }

    @Test
    void pagesBackwardsWithoutGapsOrDuplicates() {
        List<Candle> c = provider.candles(BTC, Timeframe.H1, 2200);
        assertThat(c).hasSize(2200);
        assertThat(requests).hasSize(3);
        assertThat(requests.get(1).get("endTime")).isEqualTo(String.valueOf(T0 + (HISTORY - 1000) * H - 1));
        for (int i = 1; i < c.size(); i++) {
            assertThat(c.get(i).openTime().toEpochMilli() - c.get(i - 1).openTime().toEpochMilli()).isEqualTo(H); // oldest first, contiguous
        }
        assertThat(c.getLast().openTime().toEpochMilli()).isEqualTo(T0 + (HISTORY - 1) * H);
    }

    @Test
    void stopsAtTheStartOfHistory() {
        assertThat(provider.candles(BTC, Timeframe.H1, 5000)).hasSize(HISTORY);
        assertThat(requests).hasSize(3); // 1000 + 1000 + 500 (short page: nothing older)
    }
}
