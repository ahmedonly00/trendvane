package com.trendvane.marketdata;

import com.trendvane.instrument.Instrument;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

/**
 * Twelve Data REST (forex and gold). Licence: the free Basic plan is for personal/internal use, so this is for
 * internal demos only. The plan gives a last price, not bid/ask: the spread is SIMULATED and flagged on the quote.
 */
@Component
class TwelveDataProvider implements MarketDataProvider {

    static final int PER_MINUTE = 8;
    static final int PER_DAY = 800;
    private static final DateTimeFormatter BAR_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final RestClient http;
    private final String apiKey;
    private final StringRedisTemplate redis;

    TwelveDataProvider(@Value("${trendvane.market.twelvedata.url:https://api.twelvedata.com}") String url,
                       @Value("${trendvane.market.twelvedata.api-key:}") String apiKey, StringRedisTemplate redis) {
        this.http = HttpClients.create(url);
        this.apiKey = apiKey;
        this.redis = redis;
    }

    @Override public String id() { return "TWELVEDATA"; }
    @Override public String sourceLabel() { return "TWELVEDATA"; }
    @Override public boolean isConfigured() { return !apiKey.isBlank(); }
    // Longer caches keep a single viewer within 8 requests/minute.
    @Override public Duration quoteTtl() { return Duration.ofSeconds(20); }
    @Override public Duration candleTtl(Timeframe tf) { return tf.compareTo(Timeframe.M30) <= 0 ? Duration.ofSeconds(60) : Duration.ofMinutes(5); }

    @Override
    public List<Candle> candles(Instrument instrument, Timeframe tf, int count) {
        return parseCandles(get("/time_series", Map.of("symbol", instrument.providerSymbol(), "interval", interval(tf),
            "outputsize", Math.min(count, 5000), "timezone", "UTC", "order", "asc")), tf, Instant.now());
    }

    @Override
    public Quote quote(Instrument instrument) {
        return parseQuote(instrument, get("/quote", Map.of("symbol", instrument.providerSymbol(), "interval", "1min", "timezone", "UTC")), Instant.now());
    }

    static List<Candle> parseCandles(JsonNode body, Timeframe tf, Instant now) {
        JsonNode arr = body.path("values");
        List<Candle> out = new ArrayList<>(arr.size());
        for (JsonNode v : arr) {
            Instant open = barTime(v.path("datetime").asString());
            JsonNode vol = v.path("volume");
            out.add(new Candle(open, dec(v, "open"), dec(v, "high"), dec(v, "low"), dec(v, "close"),
                vol.isMissingNode() || vol.asString().isBlank() ? BigDecimal.ZERO : new BigDecimal(vol.asString()),
                !open.plus(tf.duration()).isAfter(now)));
        }
        return out;
    }

    static Quote parseQuote(Instrument inst, JsonNode q, Instant now) {
        BigDecimal last = dec(q, "close");
        // last_quote_at is the time of the latest price; without it, the 1min bar's start is at most a minute older.
        long lastQuote = q.path("last_quote_at").asLong(0);
        long barStart = q.path("timestamp").asLong(0);
        if (lastQuote == 0 && barStart == 0) throw new ProviderException("Twelve Data quote has no timestamp for " + inst.symbol());
        Instant asOf = lastQuote > 0 ? Instant.ofEpochSecond(lastQuote) : Instant.ofEpochSecond(barStart).plusSeconds(60);
        if (asOf.isAfter(now)) asOf = now;
        BigDecimal half = simulatedSpread(inst).divide(BigDecimal.TWO, inst.pricePrecision() + 1, RoundingMode.HALF_EVEN);
        return new Quote(inst.symbol(), last.subtract(half), last.add(half), asOf, "TWELVEDATA", true);
    }

    /** shortcut: one fixed spread per asset class (1 pip FX); use a bid/ask plan or broker feed before comparing paper results with real fills. */
    static BigDecimal simulatedSpread(Instrument inst) {
        return switch (inst.assetClass()) {
            case "METAL" -> inst.pipSize().multiply(BigDecimal.valueOf(30));
            case "INDEX" -> inst.pipSize().multiply(BigDecimal.TWO);
            default -> inst.pipSize();
        };
    }

    static String interval(Timeframe tf) {
        return switch (tf) {
            case M1 -> "1min";
            case M5 -> "5min";
            case M15 -> "15min";
            case M30 -> "30min";
            case H1 -> "1h";
            case H4 -> "4h";
            case D1 -> "1day";
            case W1 -> "1week";
        };
    }

    /** Shared budget across all app instances, so the plan limit returns UNAVAILABLE/STALE instead of a vendor 429. */
    void acquire() {
        long minute = Instant.now().getEpochSecond() / 60;
        if (over("md:td:min:" + minute, PER_MINUTE, Duration.ofSeconds(70))
            || over("md:td:day:" + LocalDate.now(ZoneOffset.UTC), PER_DAY, Duration.ofHours(25))) {
            throw new ProviderException("Twelve Data request budget reached");
        }
    }

    private boolean over(String key, int limit, Duration ttl) {
        Long n = redis.opsForValue().increment(key);
        if (n != null && n == 1) redis.expire(key, ttl);
        return n != null && n > limit;
    }

    private JsonNode get(String path, Map<String, Object> params) {
        if (!isConfigured()) throw new ProviderException("Twelve Data API key not configured");
        acquire();
        try {
            JsonNode body = http.get().uri(b -> {
                b.path(path);
                params.forEach(b::queryParam);
                return b.queryParam("apikey", apiKey).build();
            }).retrieve().body(JsonNode.class);
            if (body == null) throw new ProviderException("Empty Twelve Data response");
            // Errors (bad key, plan limits, unknown symbol) come back as {"code":..,"message":..,"status":"error"}.
            if ("error".equals(body.path("status").asString())) {
                throw new ProviderException("Twelve Data error " + body.path("code").asInt() + ": " + body.path("message").asString());
            }
            return body;
        } catch (RestClientResponseException e) {
            throw new ProviderException("Twelve Data HTTP " + e.getStatusCode().value());
        } catch (RestClientException e) {
            // Exception class only: the request URL carries the key and must not reach the logs.
            throw new ProviderException("Twelve Data request failed: " + e.getClass().getSimpleName());
        }
    }

    private static Instant barTime(String s) {
        return s.length() == 10 ? LocalDate.parse(s).atStartOfDay(ZoneOffset.UTC).toInstant()
            : LocalDateTime.parse(s, BAR_TIME).toInstant(ZoneOffset.UTC);
    }

    private static BigDecimal dec(JsonNode node, String field) {
        String v = node.path(field).asString();
        if (v == null || v.isBlank()) throw new ProviderException("Twelve Data field missing: " + field);
        return new BigDecimal(v);
    }
}
