package com.trendvane.trading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** User B must never read or change anything that belongs to user A. Analyses are covered in AnalysisApiTest. */
@IntegrationTest
class CrossTenantTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean MarketDataService market;
    String alice;
    String bob;

    @BeforeEach
    void setUp() throws Exception {
        when(market.quote(any())).thenReturn(Optional.empty());
        when(market.quote(eq("BTCUSD"))).thenReturn(Optional.of(
            new Quote("BTCUSD", new BigDecimal("100.00"), new BigDecimal("100.10"), Instant.now(), "BINANCE")));
        Instant start = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(60, ChronoUnit.HOURS);
        List<Candle> bars = new ArrayList<>();
        for (int i = 0; i < 60; i++) bars.add(new Candle(start.plus(i, ChronoUnit.HOURS), new BigDecimal("100"),
            new BigDecimal("101"), new BigDecimal("99"), new BigDecimal("100"), BigDecimal.ONE, true));
        when(market.series(any(), any(), anyInt())).thenAnswer(inv -> new CandleSeries(inv.getArgument(0), inv.getArgument(1),
            "BINANCE", Instant.now(), DataStatus.LIVE, null, bars));
        jdbc.update("UPDATE global_settings SET value = 'false' WHERE key = 'trading_halted'");
        alice = TestAuth.newUserBearer(mvc);
        bob = TestAuth.newUserBearer(mvc);
    }

    String call(MockHttpServletRequestBuilder req, String user) throws Exception {
        return mvc.perform(req.header("Authorization", user)).andReturn().getResponse().getContentAsString();
    }

    String openAlicePosition() throws Exception {
        String o = mvc.perform(post("/api/v1/trading/orders").header("Authorization", alice).header("Idempotency-Key", "x1")
                .contentType(MediaType.APPLICATION_JSON).content("{\"symbol\":\"BTCUSD\",\"side\":\"BUY\",\"volume\":1,\"stopLoss\":98.00}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(o, "$.positionId");
    }

    @Test
    void ordersPositionsAndAccountArePrivate() throws Exception {
        String pos = openAlicePosition();
        mvc.perform(get("/api/v1/trading/positions").header("Authorization", bob)).andExpect(jsonPath("$.items.length()").value(0));
        mvc.perform(get("/api/v1/trading/orders").header("Authorization", bob)).andExpect(jsonPath("$.items.length()").value(0));
        mvc.perform(get("/api/v1/trading/account").header("Authorization", bob)).andExpect(jsonPath("$.balance").value("10000.00"));

        mvc.perform(post("/api/v1/trading/positions/" + pos + "/close").header("Authorization", bob)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/trading/positions").header("Authorization", alice))
            .andExpect(jsonPath("$.items[0].id").value(pos)).andExpect(jsonPath("$.items[0].status").value("OPEN"));
    }

    @Test
    void sameIdempotencyKeyFromAnotherUserIsANewOrder() throws Exception {
        openAlicePosition();
        mvc.perform(post("/api/v1/trading/orders").header("Authorization", bob).header("Idempotency-Key", "x1")
                .contentType(MediaType.APPLICATION_JSON).content("{\"symbol\":\"BTCUSD\",\"side\":\"BUY\",\"volume\":1,\"stopLoss\":98.00}"))
            .andExpect(status().isCreated());
        mvc.perform(get("/api/v1/trading/positions").header("Authorization", bob)).andExpect(jsonPath("$.items.length()").value(1));
        mvc.perform(get("/api/v1/trading/positions").header("Authorization", alice)).andExpect(jsonPath("$.items.length()").value(1));
    }

    @Test
    void riskProfileAndKillSwitchAffectOnlyTheirOwner() throws Exception {
        String pos = openAlicePosition();
        String aliceProfile = call(get("/api/v1/trading/risk-profile"), alice);
        mvc.perform(put("/api/v1/trading/risk-profile").header("Authorization", bob).contentType(MediaType.APPLICATION_JSON)
                .content("{\"maxRiskPctPerTrade\":0.5,\"maxLot\":1,\"maxOpenPositions\":1,\"maxExposurePctPerInstrument\":10,\"maxDailyLossPct\":1}"))
            .andExpect(status().isOk());
        mvc.perform(post("/api/v1/trading/kill-switch").header("Authorization", bob).contentType(MediaType.APPLICATION_JSON)
            .content("{\"enabled\":true,\"closePositions\":true}")).andExpect(status().isOk());

        assertThat(call(get("/api/v1/trading/risk-profile"), alice)).isEqualTo(aliceProfile);
        mvc.perform(get("/api/v1/trading/positions").header("Authorization", alice))
            .andExpect(jsonPath("$.items[0].id").value(pos)).andExpect(jsonPath("$.items[0].status").value("OPEN"));
    }

    @Test
    void watchlistIsPrivate() throws Exception {
        String bobBefore = call(get("/api/v1/watchlist"), bob);
        mvc.perform(put("/api/v1/watchlist/ETHUSD").header("Authorization", alice)).andExpect(status().is2xxSuccessful());
        assertThat(call(get("/api/v1/watchlist"), bob)).isEqualTo(bobBefore);
        mvc.perform(delete("/api/v1/watchlist/ETHUSD").header("Authorization", bob));
        assertThat(call(get("/api/v1/watchlist"), alice)).contains("ETHUSD");
    }

    @Test
    void everyUserEndpointNeedsALogin() throws Exception {
        for (var req : List.of(get("/api/v1/me"), get("/api/v1/watchlist"), get("/api/v1/analyses"), get("/api/v1/trading/account"),
                get("/api/v1/trading/orders"), get("/api/v1/trading/positions"), get("/api/v1/trading/risk-profile"),
                post("/api/v1/analyses"), post("/api/v1/trading/orders"), post("/api/v1/trading/kill-switch"))) {
            int s = mvc.perform(req).andReturn().getResponse().getStatus();
            assertThat(s).as(req.toString()).isEqualTo(401);
        }
    }
}
