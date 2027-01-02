package com.trendvane.marketdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.trendvane.IntegrationTest;
import com.trendvane.TestAuth;
import com.trendvane.instrument.InstrumentService;
import com.trendvane.shared.SessionRevocations;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

@IntegrationTest
class QuoteStreamTest {

    @Autowired MockMvc mvc;
    @Autowired QuoteStream stream;
    @Autowired SessionRevocations revocations;
    @Autowired ObjectMapper json;
    @MockitoBean MarketDataService market;
    String auth;

    @BeforeEach
    void setUp() throws Exception {
        when(market.series(anyString(), any(), anyInt()))
            .thenReturn(new CandleSeries("BTCUSD", Timeframe.D1, "BINANCE", null, DataStatus.LIVE, null, List.of()));
        when(market.quote(anyString())).thenAnswer(inv -> Optional.of(new Quote(inv.getArgument(0),
            new BigDecimal("47910.00"), new BigDecimal("47910.01"), Instant.now(), "BINANCE")));
        auth = TestAuth.newUserBearer(mvc);
    }

    private MockHttpServletResponse open(String token, String symbols) throws Exception {
        return mvc.perform(get("/api/v1/stream/quotes").param("symbols", symbols).header("Authorization", token))
            .andExpect(request().asyncStarted()).andReturn().getResponse();
    }

    @Test
    void sendsCurrentQuotesAtOnceThenOnlyChanges() throws Exception {
        int before = stream.open();
        MockHttpServletResponse res = open(auth, "BTCUSD,ethusd");
        assertThat(res.getHeader("X-Accel-Buffering")).isEqualTo("no");
        String body = res.getContentAsString();
        assertThat(body).contains("event:quote", "\"symbol\":\"BTCUSD\"", "\"symbol\":\"ETHUSD\"", "\"bid\":\"47910.00\"");
        stream.tick();
        assertThat(res.getContentAsString()).isEqualTo(body); // nothing changed, nothing sent

        when(market.quote("BTCUSD")).thenReturn(Optional.of(new Quote("BTCUSD", new BigDecimal("47911.50"),
            new BigDecimal("47911.51"), Instant.now(), "BINANCE")));
        stream.tick();
        String added = res.getContentAsString().substring(body.length());
        assertThat(added).contains("47911.50").doesNotContain("ETHUSD");
        assertThat(stream.open()).isEqualTo(before + 1);
    }

    @Test
    void signingOutEndsTheStream() throws Exception {
        int before = stream.open();
        var result = mvc.perform(get("/api/v1/stream/quotes").param("symbols", "BTCUSD").header("Authorization", auth))
            .andExpect(request().asyncStarted()).andReturn();
        String payload = new String(Base64.getUrlDecoder().decode(auth.substring("Bearer ".length()).split("\\.")[1]));
        String sid = (String) json.readValue(payload, Map.class).get("sid");
        revocations.revoke(List.of(UUID.fromString(sid)));
        stream.tick();
        assertThat(stream.open()).isEqualTo(before);
        // the ended stream's async dispatch must pass security and finish cleanly, not 401/403 or 500
        mvc.perform(asyncDispatch(result)).andExpect(status().isOk());
    }

    @Test
    void aClientThatStopsReadingDoesNotHoldUpTheOthers() throws Exception {
        var release = new java.util.concurrent.CountDownLatch(1);
        var stuck = new org.springframework.web.servlet.mvc.method.annotation.SseEmitter(60_000L) {
            @Override public void send(SseEventBuilder b) throws java.io.IOException {
                try { release.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
        };
        var got = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var fine = new org.springframework.web.servlet.mvc.method.annotation.SseEmitter(60_000L) {
            @Override public void send(SseEventBuilder b) { got.add(b.build().toString()); }
        };
        UUID user = UUID.randomUUID();
        stream.subscribe(user, null, List.of("BTCUSD"), stuck);
        stream.subscribe(UUID.randomUUID(), null, List.of("BTCUSD"), fine);
        try {
            long t0 = System.nanoTime();
            stream.tick();
            stream.tick(); // the stuck one is still sending: skipped, not queued again
            assertThat((System.nanoTime() - t0) / 1_000_000).isLessThan(2 * QuoteStream.TICK_WAIT_MS + 500);
            assertThat(got).hasSize(1); // delivered on the first tick despite the stuck client; unchanged price after
        } finally {
            release.countDown();
        }
    }

    @Test
    void requestsAreValidatedAndLimited() throws Exception {
        mvc.perform(get("/api/v1/stream/quotes").param("symbols", "BTCUSD")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/stream/quotes").param("symbols", "NOPE").header("Authorization", auth)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/stream/quotes").param("symbols", " , ").header("Authorization", auth)).andExpect(status().isBadRequest());
        String user = TestAuth.newUserBearer(mvc);
        for (int i = 0; i < QuoteStream.MAX_PER_USER; i++) open(user, "BTCUSD");
        mvc.perform(get("/api/v1/stream/quotes").param("symbols", "BTCUSD").header("Authorization", user))
            .andExpect(status().isTooManyRequests());
    }

    @Test
    void binanceUpdatesAreCheckedThrottledAndCached() {
        MarketDataService svc = mock(MarketDataService.class);
        BinanceStream s = new BinanceStream("wss://unused", svc, mock(InstrumentService.class), json);
        s.bySymbol = Map.of("BTCUSDT", "BTCUSD");
        Instant t = Instant.parse("2027-01-01T12:00:00Z");
        s.handle("{\"stream\":\"btcusdt@bookTicker\",\"data\":{\"s\":\"BTCUSDT\",\"b\":\"47910.00\",\"a\":\"47910.01\"}}", t);
        s.handle("{\"data\":{\"s\":\"BTCUSDT\",\"b\":\"47911.00\",\"a\":\"47911.01\"}}", t.plusMillis(50)); // too soon: skipped
        s.handle("{\"data\":{\"s\":\"BTCUSDT\",\"b\":\"47912.00\",\"a\":\"47911.00\"}}", t.plusMillis(500)); // crossed book: rejected
        s.handle("{\"data\":{\"s\":\"XRPUSDT\",\"b\":\"1\",\"a\":\"1\"}}", t.plusMillis(600)); // not ours
        ArgumentCaptor<Quote> q = ArgumentCaptor.forClass(Quote.class);
        verify(svc).cacheQuote(q.capture(), any());
        assertThat(q.getValue().bid()).isEqualByComparingTo("47910.00");
        assertThat(q.getValue().symbol()).isEqualTo("BTCUSD");
        s.handle("{\"data\":{\"s\":\"BTCUSDT\",\"b\":\"47913.00\",\"a\":\"47913.01\"}}", t.plusMillis(700));
        verify(svc, org.mockito.Mockito.times(2)).cacheQuote(any(), any());
        verify(svc, never()).quote(anyString());
    }
}
