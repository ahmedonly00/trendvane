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

/**
 * OANDA v20 REST (practice environment). Licence: internal use within the organisation only,
 * so this adapter is for internal demos; a display-licensed vendor is required before public launch.
 */
@Component
class OandaProvider implements MarketDataProvider {

    private final RestClient http;
    private final String token;

    OandaProvider(@Value("${trendvane.market.oanda.url:https://api-fxpractice.oanda.com}") String url,
                  @Value("${trendvane.market.oanda.token:}") String token) {
        this.http = HttpClients.create(url);
        this.token = token;
    }

    @Override public String id() { return "OANDA"; }
    @Override public String sourceLabel() { return "OANDA_PRACTICE"; }
    @Override public boolean isConfigured() { return !token.isBlank(); }

    @Override
    public List<Candle> candles(Instrument instrument, Timeframe tf, int count) {
        JsonNode body = get("/v3/instruments/{i}/candles?granularity={g}&count={c}&price=M",
            instrument.providerSymbol(), tf.oanda(), Math.min(count, 5000));
        JsonNode arr = body.path("candles");
        List<Candle> out = new ArrayList<>(arr.size());
        for (int i = 0; i < arr.size(); i++) {
            JsonNode c = arr.get(i);
            JsonNode m = c.path("mid");
            out.add(new Candle(Instant.parse(c.path("time").asString()), dec(m, "o"), dec(m, "h"), dec(m, "l"), dec(m, "c"),
                BigDecimal.valueOf(c.path("volume").asLong()), c.path("complete").asBoolean()));
        }
        return out;
    }

    @Override
    public Quote quote(Instrument instrument) {
        // Latest 5-second bid/ask candle: needs no account id, unlike the pricing endpoint.
        JsonNode arr = get("/v3/instruments/{i}/candles?granularity=S5&count=1&price=BA", instrument.providerSymbol())
            .path("candles");
        if (arr.size() == 0) throw new ProviderException("OANDA returned no price for " + instrument.symbol());
        JsonNode c = arr.get(0);
        return new Quote(instrument.symbol(), dec(c.path("bid"), "c"), dec(c.path("ask"), "c"),
            Instant.parse(c.path("time").asString()), sourceLabel());
    }

    private JsonNode get(String uri, Object... vars) {
        if (!isConfigured()) throw new ProviderException("OANDA token not configured");
        try {
            JsonNode body = http.get().uri(uri, vars).header("Authorization", "Bearer " + token)
                .header("Accept-Datetime-Format", "RFC3339").retrieve().body(JsonNode.class);
            if (body == null) throw new ProviderException("Empty OANDA response");
            return body;
        } catch (RestClientException e) {
            throw new ProviderException("OANDA request failed: " + e.getClass().getSimpleName(), e);
        }
    }

    private static BigDecimal dec(JsonNode node, String field) {
        String v = node.path(field).asString();
        if (v == null || v.isBlank()) throw new ProviderException("OANDA field missing: " + field);
        return new BigDecimal(v);
    }
}
