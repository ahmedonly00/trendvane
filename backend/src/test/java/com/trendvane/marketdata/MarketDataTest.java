package com.trendvane.marketdata;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.trendvane.IntegrationTest;
import com.trendvane.TestAuth;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@IntegrationTest
class MarketDataTest {

    @Autowired MockMvc mvc;
    @Autowired StringRedisTemplate redis;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean BinanceProvider binance;
    String auth;

    @BeforeEach
    void setUp() throws Exception {
        var keys = redis.keys("md:*");
        if (keys != null && !keys.isEmpty()) redis.delete(keys);
        jdbc.update("DELETE FROM candles");
        when(binance.id()).thenReturn("BINANCE");
        when(binance.sourceLabel()).thenReturn("BINANCE");
        when(binance.isConfigured()).thenReturn(true);
        auth = TestAuth.newUserBearer(mvc);
    }

    private static List<Candle> hourly(int n, boolean withInsaneBar) {
        Instant start = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(n - 1, ChronoUnit.HOURS);
        List<Candle> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            BigDecimal o = BigDecimal.valueOf(100 + i);
            out.add(new Candle(start.plus(i, ChronoUnit.HOURS), o, o.add(BigDecimal.TWO), o.subtract(BigDecimal.ONE),
                o.add(BigDecimal.ONE), BigDecimal.TEN, i < n - 1));
        }
        if (withInsaneBar) {
            Candle bad = out.get(1);
            out.set(1, new Candle(bad.openTime(), bad.open(), BigDecimal.ONE, bad.low(), bad.close(), bad.volume(), true));
        }
        return out;
    }

    @Test
    void servesValidatedLiveCandlesAndCachesInDatabase() throws Exception {
        when(binance.candles(any(), any(), anyInt())).thenReturn(hourly(5, true));
        mvc.perform(get("/api/v1/instruments/BTCUSD/candles?tf=H1&limit=50").header("Authorization", auth))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.dataStatus").value("LIVE"))
            .andExpect(jsonPath("$.source").value("BINANCE"))
            .andExpect(jsonPath("$.candles.length()").value(4)) // insane bar dropped, not repaired
            .andExpect(jsonPath("$.candles[3].complete").value(false));
        mvc.perform(get("/api/v1/instruments/BTCUSD/candles?tf=H1&limit=50").header("Authorization", auth))
            .andExpect(jsonPath("$.candles.length()").value(4));
        verify(binance, times(1)).candles(any(), any(), anyInt()); // second read served from store
    }

    @Test
    void providerFailureFallsBackToStoredDataMarkedStale() throws Exception {
        when(binance.candles(any(), any(), anyInt())).thenReturn(hourly(5, false));
        mvc.perform(get("/api/v1/instruments/BTCUSD/candles?tf=H1").header("Authorization", auth));
        redis.delete("md:sync:BTCUSD:H1");
        when(binance.candles(any(), any(), anyInt())).thenThrow(new ProviderException("down"));
        mvc.perform(get("/api/v1/instruments/BTCUSD/candles?tf=H1").header("Authorization", auth))
            .andExpect(jsonPath("$.dataStatus").value("STALE"))
            .andExpect(jsonPath("$.message").value("Market data provider unavailable; showing stored data"))
            .andExpect(jsonPath("$.candles.length()").value(5));
    }

    @Test
    void unconfiguredProviderIsReportedUnavailableNeverFaked() throws Exception {
        // OANDA token is blank in tests
        mvc.perform(get("/api/v1/instruments/EURUSD/candles?tf=H1").header("Authorization", auth))
            .andExpect(jsonPath("$.dataStatus").value("UNAVAILABLE"))
            .andExpect(jsonPath("$.candles.length()").value(0));
        mvc.perform(get("/api/v1/instruments/EURUSD/quote").header("Authorization", auth))
            .andExpect(jsonPath("$.dataStatus").value("UNAVAILABLE"))
            .andExpect(jsonPath("$.bid").doesNotExist());
    }

    @Test
    void quoteAndIndicatorsAndValidation() throws Exception {
        when(binance.quote(any())).thenReturn(new Quote("BTCUSD", new BigDecimal("100.10"), new BigDecimal("100.20"),
            Instant.now(), "BINANCE"));
        when(binance.candles(any(), any(), anyInt())).thenReturn(hourly(60, false));
        mvc.perform(get("/api/v1/instruments/BTCUSD/quote").header("Authorization", auth))
            .andExpect(jsonPath("$.bid").value("100.10"))
            .andExpect(jsonPath("$.spread").value("0.10"))
            .andExpect(jsonPath("$.dataStatus").value("LIVE"));
        mvc.perform(get("/api/v1/instruments/BTCUSD/indicators?tf=H1&limit=30").header("Authorization", auth))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.times.length()").value(30))
            .andExpect(jsonPath("$.series.ema20[29]").isNumber())
            .andExpect(jsonPath("$.series.ema200[29]").doesNotExist()); // not enough history: null, not invented
        mvc.perform(get("/api/v1/instruments/BTCUSD/candles?tf=Y9").header("Authorization", auth))
            .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/instruments/NOPE/candles").header("Authorization", auth))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/instruments")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/instruments").header("Authorization", auth))
            .andExpect(jsonPath("$.length()").value(13));
    }

    @Test
    void adminSeesEachProvidersLastSuccessAndFailure() throws Exception {
        when(binance.candles(any(), any(), anyInt())).thenReturn(hourly(5, false));
        mvc.perform(get("/api/v1/instruments/BTCUSD/candles?tf=H1").header("Authorization", auth));
        when(binance.quote(any())).thenThrow(new ProviderException("Binance request failed: HTTP 451"));
        mvc.perform(get("/api/v1/instruments/BTCUSD/quote").header("Authorization", auth));

        String admin = TestAuth.adminBearer(mvc);
        mvc.perform(get("/api/v1/admin/providers").header("Authorization", admin))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.binanceStream").value("OFF")) // disabled in tests
            .andExpect(jsonPath("$.providers[?(@.id=='BINANCE')].lastSuccess").isNotEmpty())
            .andExpect(jsonPath("$.providers[?(@.id=='BINANCE')].lastErrorMessage").value("Binance request failed: HTTP 451"))
            .andExpect(jsonPath("$.providers[?(@.id=='TWELVEDATA')].details.perMinuteLimit").value(TwelveDataProvider.PER_MINUTE));
        mvc.perform(get("/api/v1/admin/providers").header("Authorization", auth)).andExpect(status().isForbidden());
    }

    @Test
    void aFailedQuoteIsNotRetriedStraightAway() throws Exception {
        when(binance.quote(any())).thenThrow(new ProviderException("Binance request failed: HTTP 451"));
        for (int i = 0; i < 3; i++) {
            mvc.perform(get("/api/v1/instruments/BTCUSD/quote").header("Authorization", auth))
                .andExpect(jsonPath("$.dataStatus").value("UNAVAILABLE"));
        }
        verify(binance, times(1)).quote(any()); // the next try waits MarketDataService.QUOTE_RETRY_AFTER
        redis.delete("md:quote-fail:BTCUSD");
        mvc.perform(get("/api/v1/instruments/BTCUSD/quote").header("Authorization", auth));
        verify(binance, times(2)).quote(any());
    }
}
