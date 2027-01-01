package com.trendvane.marketdata;

import com.trendvane.instrument.Instrument;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

/** Binance public market-data endpoint (no key). Geo-restricted in some regions: failures surface as UNAVAILABLE. */
@Component
class BinanceProvider implements MarketDataProvider {

    private final RestClient http;

    BinanceProvider(@Value("${trendvane.market.binance.url:https://data-api.binance.vision}") String url) {
        this.http = HttpClients.create(url);
    }

    @Override public String id() { return "BINANCE"; }
    @Override public String sourceLabel() { return "BINANCE"; }
    @Override public boolean isConfigured() { return true; }

    static final int PAGE = 1000; // Binance klines maximum per request

    /** Pages backwards with endTime when more than one request's worth is asked for (backtests: up to 5000). */
    @Override
    public List<Candle> candles(Instrument instrument, Timeframe tf, int count) {
        long now = System.currentTimeMillis();
        List<Candle> out = new ArrayList<>();
        Long endTime = null;
        while (out.size() < count) {
            int want = Math.min(PAGE, count - out.size());
            JsonNode arr = endTime == null
                ? get("/api/v3/klines?symbol={s}&interval={i}&limit={l}", instrument.providerSymbol(), tf.binance(), want)
                : get("/api/v3/klines?symbol={s}&interval={i}&limit={l}&endTime={e}", instrument.providerSymbol(), tf.binance(),
                    want, endTime);
            List<Candle> page = new ArrayList<>(arr.size());
            for (int i = 0; i < arr.size(); i++) {
                JsonNode k = arr.get(i);
                page.add(new Candle(Instant.ofEpochMilli(k.get(0).asLong()), new BigDecimal(k.get(1).asString()),
                    new BigDecimal(k.get(2).asString()), new BigDecimal(k.get(3).asString()),
                    new BigDecimal(k.get(4).asString()), new BigDecimal(k.get(5).asString()), k.get(6).asLong() < now));
            }
            out.addAll(0, page); // older pages go in front, so the list stays oldest first
            if (page.size() < want) break; // reached the start of the symbol's history
            endTime = page.getFirst().openTime().toEpochMilli() - 1;
        }
        return out;
    }

    @Override
    public Quote quote(Instrument instrument) {
        JsonNode t = get("/api/v3/ticker/bookTicker?symbol={s}", instrument.providerSymbol());
        // bookTicker carries no timestamp: it is the live top of book at response time.
        return new Quote(instrument.symbol(), new BigDecimal(t.path("bidPrice").asString()),
            new BigDecimal(t.path("askPrice").asString()), Instant.now(), sourceLabel());
    }

    private JsonNode get(String uri, Object... vars) {
        try {
            JsonNode body = http.get().uri(uri, vars).retrieve().body(JsonNode.class);
            if (body == null) throw new ProviderException("Empty Binance response");
            return body;
        } catch (RestClientException e) {
            throw new ProviderException("Binance request failed: " + e.getClass().getSimpleName(), e);
        }
    }
}
