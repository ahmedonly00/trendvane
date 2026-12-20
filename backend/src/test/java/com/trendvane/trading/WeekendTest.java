package com.trendvane.trading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.trendvane.IntegrationTest;
import com.trendvane.TestAuth;
import com.trendvane.marketdata.Candle;
import com.trendvane.marketdata.CandleSeries;
import com.trendvane.marketdata.DataStatus;
import com.trendvane.marketdata.MarketDataService;
import com.trendvane.marketdata.Quote;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Forex closes Friday 22:00 to Sunday 22:00 UTC (winter); the vendor keeps quoting, but nothing trades. Crypto does. */
@IntegrationTest
class WeekendTest {

    static final Instant FRIDAY = Instant.parse("2026-12-18T12:00:00Z");
    static final Instant SATURDAY = Instant.parse("2026-12-19T12:00:00Z");
    static final Instant SUNDAY_OPEN = Instant.parse("2026-12-20T22:00:00Z");

    @Autowired MockMvc mvc;
    @Autowired TradingService trading;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean MarketDataService market;
    @MockitoBean Clock clock;
    final Map<String, Quote> quotes = new ConcurrentHashMap<>();
    String auth;

    @BeforeEach
    void setUp() throws Exception {
        when(clock.instant()).thenReturn(FRIDAY);
        quote("BTCUSD", "100.00", "100.10");
        quote("EURUSD", "1.07000", "1.07010");
        when(market.quote(anyString())).thenAnswer(inv -> Optional.ofNullable(quotes.get((String) inv.getArgument(0))));
        when(market.series(any(), any(), anyInt())).thenAnswer(inv -> {
            boolean eur = "EURUSD".equals(inv.getArgument(0));
            return new CandleSeries(inv.getArgument(0), inv.getArgument(1), "TEST", Instant.now(), DataStatus.LIVE, null,
                bars(eur ? "1.0700" : "100", eur ? "0.0010" : "1"));
        });
        jdbc.update("UPDATE global_settings SET value = 'false' WHERE key = 'trading_halted'");
        auth = TestAuth.newUserBearer(mvc);
    }

    void quote(String symbol, String bid, String ask) {
        quotes.put(symbol, new Quote(symbol, new BigDecimal(bid), new BigDecimal(ask), Instant.now(), "TEST"));
    }

    /** 60 flat hourly bars of range 2 x half -> ATR(14, H1) = 2 x half. */
    static List<Candle> bars(String mid, String half) {
        BigDecimal m = new BigDecimal(mid), h = new BigDecimal(half);
        Instant start = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(60, ChronoUnit.HOURS);
        List<Candle> out = new ArrayList<>();
        for (int i = 0; i < 60; i++) out.add(new Candle(start.plus(i, ChronoUnit.HOURS), m, m.add(h), m.subtract(h), m, BigDecimal.ONE, true));
        return out;
    }

    ResultActions order(String key, String symbol, String volume, String stop) throws Exception {
        return mvc.perform(post("/api/v1/trading/orders").header("Authorization", auth).header("Idempotency-Key", key)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"symbol\":\"%s\",\"side\":\"BUY\",\"volume\":%s,\"stopLoss\":%s}".formatted(symbol, volume, stop)));
    }

    String positionStatus(String positionId) {
        return jdbc.queryForObject("SELECT status FROM positions WHERE id = ?::uuid", String.class, positionId);
    }

    @Test
    void forexWaitsForSundayOpenWhileCryptoTrades() throws Exception {
        String eur = JsonPath.read(order("w1", "EURUSD", "0.01", "1.06900").andExpect(jsonPath("$.status").value("FILLED"))
            .andReturn().getResponse().getContentAsString(), "$.positionId");

        when(clock.instant()).thenReturn(SATURDAY);
        mvc.perform(get("/api/v1/instruments/EURUSD/quote").header("Authorization", auth))
            .andExpect(jsonPath("$.dataStatus").value("CLOSED")).andExpect(jsonPath("$.marketReopensAt").value("2026-12-20T22:00:00Z"))
            .andExpect(jsonPath("$.bid").value("1.07000")); // the vendor's latest value is still shown, labelled closed
        mvc.perform(get("/api/v1/instruments/EURUSD/candles").header("Authorization", auth)).andExpect(jsonPath("$.dataStatus").value("CLOSED"));
        mvc.perform(get("/api/v1/instruments/BTCUSD/quote").header("Authorization", auth))
            .andExpect(jsonPath("$.dataStatus").value("LIVE")).andExpect(jsonPath("$.marketReopensAt").doesNotExist());

        order("w2", "EURUSD", "0.02", "1.06900").andExpect(status().isUnprocessableContent())
            .andExpect(jsonPath("$.code").value("RISK_MARKET_CLOSED"))
            .andExpect(jsonPath("$.message").value("The EURUSD market is closed for the weekend. It reopens Sunday 22:00 UTC."));
        String btc = JsonPath.read(order("w3", "BTCUSD", "1", "98.00").andExpect(jsonPath("$.status").value("FILLED"))
            .andReturn().getResponse().getContentAsString(), "$.positionId");

        quote("EURUSD", "1.06800", "1.06810"); // weekend quote below the stop
        trading.markAll();
        assertThat(positionStatus(eur)).isEqualTo("OPEN");
        mvc.perform(post("/api/v1/trading/positions/" + eur + "/close").header("Authorization", auth))
            .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("RISK_MARKET_CLOSED"));

        mvc.perform(post("/api/v1/trading/kill-switch").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":true,\"closePositions\":true}"))
            .andExpect(jsonPath("$.closed").value(1)).andExpect(jsonPath("$.notClosed[0]").value(eur));
        assertThat(positionStatus(btc)).isEqualTo("CLOSED");
        assertThat(positionStatus(eur)).isEqualTo("OPEN");

        when(clock.instant()).thenReturn(SUNDAY_OPEN);
        trading.markAll();
        assertThat(positionStatus(eur)).isEqualTo("CLOSED");
        assertThat(jdbc.queryForObject("SELECT close_reason FROM positions WHERE id = ?::uuid", String.class, eur)).isEqualTo("STOP_LOSS");
    }
}
