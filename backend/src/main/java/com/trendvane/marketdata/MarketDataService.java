package com.trendvane.marketdata;

import com.trendvane.instrument.Instrument;
import com.trendvane.instrument.InstrumentService;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Read-through market data: serves stored candles, topping up from the vendor when the
 * per-(symbol, timeframe) freshness key in Redis has expired. Never fabricates data.
 */
@Service
public class MarketDataService {

    private static final Logger log = LoggerFactory.getLogger(MarketDataService.class);
    public static final int MAX_LIMIT = 5000; // backtests replay up to 5000 bars; charts ask for 300

    private final InstrumentService instruments;
    private final List<MarketDataProvider> providers;
    private final CandleStore store;
    private final StringRedisTemplate redis;

    MarketDataService(InstrumentService instruments, List<MarketDataProvider> providers, CandleStore store,
                      StringRedisTemplate redis) {
        this.instruments = instruments;
        this.providers = providers;
        this.store = store;
        this.redis = redis;
    }

    public CandleSeries series(String symbol, Timeframe tf, int limit) {
        Instrument inst = instruments.require(symbol);
        int n = Math.clamp(limit, 1, MAX_LIMIT);
        MarketDataProvider provider = providerFor(inst);
        String syncKey = "md:sync:" + inst.symbol() + ":" + tf;
        String error = null;

        // The sync key holds the depth last fetched, so a deeper request (analysis: 300 bars after a 2-bar day-change lookup) fetches again.
        String synced = redis.opsForValue().get(syncKey);
        if (provider != null && provider.isConfigured() && (synced == null || !synced.matches("\\d+") || Integer.parseInt(synced) < n)) {
            try {
                List<Candle> stored = store.latest(inst.symbol(), tf, n);
                int want = stored.size() < n ? n : barsSince(stored.getLast().openTime(), tf) + 2;
                List<Candle> fetched = CandleValidator.clean(inst.symbol(), tf, provider.candles(inst, tf, Math.min(want, MAX_LIMIT)));
                store.upsert(inst.symbol(), tf, provider.sourceLabel(), fetched);
                redis.opsForValue().set(syncKey, String.valueOf(n), provider.candleTtl(tf));
                note(provider, null);
            } catch (ProviderException e) {
                note(provider, e.getMessage());
                log.warn("Candle fetch failed for {} {}: {}", inst.symbol(), tf, e.getMessage());
                error = "Market data provider unavailable";
            }
        } else if (provider == null || !provider.isConfigured()) {
            error = "No market data provider configured for " + inst.symbol();
        }

        List<Candle> candles = store.latest(inst.symbol(), tf, n);
        if (candles.isEmpty()) {
            return new CandleSeries(inst.symbol(), tf, "NONE", null, DataStatus.UNAVAILABLE, error, List.of());
        }
        Instant newest = candles.getLast().openTime();
        boolean current = newest.plus(tf.duration().multipliedBy(2)).isAfter(Instant.now());
        DataStatus status = error == null && current ? DataStatus.LIVE : DataStatus.STALE;
        String msg = error != null ? error + "; showing stored data" : current ? null : "Market closed or data delayed";
        return new CandleSeries(inst.symbol(), tf, store.sourceOf(inst.symbol(), tf), min(newest.plus(tf.duration()), Instant.now()), status, msg, candles);
    }

    /** Latest bid/ask, cached briefly in Redis. Empty when no provider can supply it. */
    /** Stores a quote where {@link #quote} reads it; used by the REST fetch and by streaming feeds. */
    void cacheQuote(Quote q, Duration ttl) {
        redis.opsForValue().set("md:quote:" + q.symbol(), q.bid().toPlainString() + "|" + q.ask().toPlainString() + "|"
            + q.asOf().toEpochMilli() + "|" + q.source() + "|" + q.spreadSimulated(), ttl);
    }

    static final Duration QUOTE_RETRY_AFTER = Duration.ofSeconds(15);

    public Optional<Quote> quote(String symbol) {
        Instrument inst = instruments.require(symbol);
        String key = "md:quote:" + inst.symbol();
        String cached = redis.opsForValue().get(key);
        if (cached != null) {
            String[] p = cached.split("\\|");
            return Optional.of(new Quote(inst.symbol(), new BigDecimal(p[0]), new BigDecimal(p[1]),
                Instant.ofEpochMilli(Long.parseLong(p[2])), p[3], p.length > 4 && Boolean.parseBoolean(p[4])));
        }
        MarketDataProvider provider = providerFor(inst);
        if (provider == null || !provider.isConfigured()) return Optional.empty();
        // after a failure, wait before asking again: price streams would otherwise retry every second and use up the budget
        String failKey = "md:quote-fail:" + inst.symbol();
        if (Boolean.TRUE.equals(redis.hasKey(failKey))) return Optional.empty();
        try {
            Quote q = provider.quote(inst);
            if (q.bid().signum() <= 0 || q.ask().compareTo(q.bid()) < 0) {
                log.warn("Rejected insane quote for {}: {}/{}", inst.symbol(), q.bid(), q.ask());
                return Optional.empty();
            }
            cacheQuote(q, provider.quoteTtl());
            note(provider, null);
            return Optional.of(q);
        } catch (ProviderException e) {
            note(provider, e.getMessage());
            redis.opsForValue().set(failKey, "1", QUOTE_RETRY_AFTER);
            log.warn("Quote fetch failed for {}: {}", inst.symbol(), e.getMessage());
            return Optional.empty();
        }
    }

    public record ProviderHealth(String id, boolean configured, Instant lastSuccess, Instant lastError, String lastErrorMessage,
                                 Map<String, Object> details) {
    }

    /** Last success and last failure per provider, shared across instances through Redis. */
    private void note(MarketDataProvider p, String error) {
        String now = String.valueOf(System.currentTimeMillis());
        if (error == null) redis.opsForHash().put("md:health:" + p.id(), "ok", now);
        else redis.opsForHash().putAll("md:health:" + p.id(), Map.of("err", now, "msg", error.length() > 200 ? error.substring(0, 200) : error));
    }

    public List<ProviderHealth> health() {
        return providers.stream().map(p -> {
            Map<Object, Object> h = redis.opsForHash().entries("md:health:" + p.id());
            return new ProviderHealth(p.id(), p.isConfigured(), at(h.get("ok")), at(h.get("err")), (String) h.get("msg"), p.details());
        }).toList();
    }

    private static Instant at(Object millis) {
        return millis == null ? null : Instant.ofEpochMilli(Long.parseLong((String) millis));
    }

    public Map<String, Boolean> providerStatus() {
        return providers.stream().collect(Collectors.toMap(MarketDataProvider::sourceLabel, MarketDataProvider::isConfigured));
    }

    private MarketDataProvider providerFor(Instrument inst) {
        return providers.stream().filter(p -> inst.provider().equals(p.id())).findFirst().orElse(null);
    }

    private static Instant min(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
    }

    private static int barsSince(Instant from, Timeframe tf) {
        long elapsed = Duration.between(from, Instant.now()).toSeconds();
        return (int) Math.max(1, elapsed / tf.duration().toSeconds());
    }
}
