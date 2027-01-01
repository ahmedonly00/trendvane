package com.trendvane.marketdata;

import com.trendvane.instrument.Instrument;
import com.trendvane.instrument.InstrumentService;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Binance top-of-book stream for the Binance instruments. Each update is cached where quotes are read, with the
 * normal quote TTL: if the stream stops, the cache expires and quotes fall back to the REST call.
 */
@Component
@ConditionalOnProperty(name = "trendvane.market.binance.stream-enabled", havingValue = "true", matchIfMissing = true)
class BinanceStream implements WebSocket.Listener {

    private static final Logger log = LoggerFactory.getLogger(BinanceStream.class);
    private static final Duration TTL = Duration.ofSeconds(3);
    private static final long MIN_WRITE_GAP_MS = 200; // bookTicker can tick many times a second

    private final String url;
    private final MarketDataService market;
    private final InstrumentService instruments;
    private final ObjectMapper json;
    private final ScheduledExecutorService reconnects = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "binance-stream");
        t.setDaemon(true);
        return t;
    });
    private final Map<String, Long> lastWrite = new ConcurrentHashMap<>();
    private final StringBuilder partial = new StringBuilder();
    volatile Map<String, String> bySymbol = Map.of(); // BTCUSDT -> BTCUSD
    private volatile long backoffSeconds = 5;
    private volatile boolean stopped;
    volatile boolean connected;

    BinanceStream(@Value("${trendvane.market.binance.stream-url:wss://data-stream.binance.vision}") String url,
                  MarketDataService market, InstrumentService instruments, ObjectMapper json) {
        this.url = url;
        this.market = market;
        this.instruments = instruments;
        this.json = json;
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        List<Instrument> binance = instruments.enabled().stream().filter(i -> "BINANCE".equals(i.provider())).toList();
        if (binance.isEmpty()) return;
        bySymbol = binance.stream().collect(Collectors.toMap(i -> i.providerSymbol().toUpperCase(Locale.ROOT), Instrument::symbol));
        connect();
    }

    @jakarta.annotation.PreDestroy
    void stop() {
        stopped = true;
        reconnects.shutdownNow();
    }

    private void connect() {
        if (stopped) return;
        String streams = bySymbol.keySet().stream().map(s -> s.toLowerCase(Locale.ROOT) + "@bookTicker").collect(Collectors.joining("/"));
        HttpClient.newHttpClient().newWebSocketBuilder().connectTimeout(Duration.ofSeconds(10))
            .buildAsync(URI.create(url + "/stream?streams=" + streams), this)
            .whenComplete((ws, e) -> {
                if (e != null) retry("connect failed: " + e.getMessage());
            });
    }

    private void retry(String why) {
        connected = false;
        if (stopped) return;
        log.warn("Binance stream {}; reconnecting in {} s (quotes use REST meanwhile)", why, backoffSeconds);
        reconnects.schedule(this::connect, backoffSeconds, TimeUnit.SECONDS);
        backoffSeconds = Math.min(backoffSeconds * 2, 60);
    }

    @Override
    public void onOpen(WebSocket ws) {
        log.info("Binance stream connected for {}", bySymbol.values());
        backoffSeconds = 5;
        connected = true;
        ws.request(1);
    }

    @Override
    public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
        partial.append(data);
        if (last) {
            String msg = partial.toString();
            partial.setLength(0);
            try {
                handle(msg, Instant.now());
            } catch (RuntimeException e) {
                log.debug("Ignored Binance stream message: {}", e.toString());
            }
        }
        ws.request(1);
        return null;
    }

    /** {"stream":"btcusdt@bookTicker","data":{"s":"BTCUSDT","b":"47910.00","a":"47910.01",...}} */
    void handle(String msg, Instant now) {
        JsonNode d = json.readTree(msg).path("data");
        String symbol = bySymbol.get(d.path("s").asString(""));
        if (symbol == null) return;
        BigDecimal bid = new BigDecimal(d.path("b").asString()), ask = new BigDecimal(d.path("a").asString());
        if (bid.signum() <= 0 || ask.compareTo(bid) < 0) return; // same sanity rule as the REST path
        long ms = now.toEpochMilli();
        Long prev = lastWrite.get(symbol);
        if (prev != null && ms - prev < MIN_WRITE_GAP_MS) return;
        lastWrite.put(symbol, ms);
        market.cacheQuote(new Quote(symbol, bid, ask, now, "BINANCE"), TTL);
    }

    @Override
    public CompletionStage<?> onClose(WebSocket ws, int status, String reason) {
        retry("closed (" + status + ")"); // Binance closes every connection after 24 h
        return null;
    }

    @Override
    public void onError(WebSocket ws, Throwable error) {
        retry("error: " + error.getMessage());
    }
}
