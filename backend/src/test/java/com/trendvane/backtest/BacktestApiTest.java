package com.trendvane.backtest;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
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
import com.trendvane.marketdata.Timeframe;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@IntegrationTest
class BacktestApiTest {

    static final String CROSS = """
        {"timeframe":"H1","entryLong":[{"left":"ema20","op":"crossesAbove","right":"ema50"}],
         "entryShort":[{"left":"ema20","op":"crossesBelow","right":"ema50"}],
         "stopLoss":{"atrMultiple":1.5},"takeProfit":{"rMultiple":2},"riskPct":1}""";

    @Autowired MockMvc mvc;
    @MockitoBean MarketDataService market;
    String auth;

    @BeforeEach
    void setUp() throws Exception {
        List<Candle> walk = BacktestEngineTest.randomWalk(2000, 11);
        when(market.series(any(), any(), anyInt())).thenAnswer(inv -> new CandleSeries(inv.getArgument(0), inv.getArgument(1),
            "BINANCE", Instant.now(), DataStatus.LIVE, null, walk.subList(0, Math.min(walk.size(), (Integer) inv.getArgument(2)))));
        when(market.series(eq("NAS100"), any(), anyInt())).thenReturn(
            new CandleSeries("NAS100", Timeframe.H1, "NONE", null, DataStatus.UNAVAILABLE, "No provider", List.of()));
        when(market.series(eq("ETHUSD"), any(), anyInt())).thenReturn(
            new CandleSeries("ETHUSD", Timeframe.H1, "BINANCE", Instant.now(), DataStatus.LIVE, null, walk.subList(0, 120)));
        auth = TestAuth.newUserBearer(mvc);
    }

    ResultActions postJson(String path, String body, String user) throws Exception {
        return mvc.perform(post(path).header("Authorization", user).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    String strategy(String user) throws Exception {
        return JsonPath.read(postJson("/api/v1/strategies", "{\"name\":\"EMA 20/50 cross\",\"definition\":" + CROSS + "}", user)
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    @Test
    void validateSaveRunAndReadBack() throws Exception {
        postJson("/api/v1/strategies/validate", CROSS, auth).andExpect(jsonPath("$.valid").value(true));
        postJson("/api/v1/strategies/validate", CROSS.replace("ema50", "vwap"), auth)
            .andExpect(jsonPath("$.valid").value(false))
            .andExpect(jsonPath("$.errors[0]").value("entryLong[0].right: unknown operand 'vwap'"));
        postJson("/api/v1/strategies", "{\"name\":\"x\",\"definition\":" + CROSS.replace("\"riskPct\":1", "\"riskPct\":9") + "}", auth)
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
            .andExpect(jsonPath("$.details.errors[0]").value("riskPct: required, between 0.01 and 5"));

        String sid = strategy(auth);
        mvc.perform(get("/api/v1/strategies").header("Authorization", auth))
            .andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.items[0].name").value("EMA 20/50 cross"))
            .andExpect(jsonPath("$.items[0].definition.stopLoss.atrMultiple").value(1.5));

        String bt = postJson("/api/v1/backtests", "{\"strategyId\":\"" + sid + "\",\"symbol\":\"btcusd\",\"bars\":1500}", auth)
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.symbol").value("BTCUSD")).andExpect(jsonPath("$.timeframe").value("H1"))
            .andExpect(jsonPath("$.dataSource").value("BINANCE"))
            .andExpect(jsonPath("$.metrics.bars").value(1500)).andExpect(jsonPath("$.metrics.startingBalance").value("10000.00"))
            .andExpect(jsonPath("$.costs.spread").exists()) // defaults per asset class when none are given
            .andExpect(jsonPath("$.trades.length()").isNumber()).andExpect(jsonPath("$.equity[0].balance").value("10000.00"))
            .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(bt, "$.id");
        int trades = JsonPath.read(bt, "$.metrics.trades");
        mvc.perform(get("/api/v1/backtests/" + id).header("Authorization", auth))
            .andExpect(jsonPath("$.metrics.trades").value(trades)).andExpect(jsonPath("$.strategyName").value("EMA 20/50 cross"));
        mvc.perform(get("/api/v1/backtests").header("Authorization", auth))
            .andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.items[0].id").value(id))
            .andExpect(jsonPath("$.items[0].trades").doesNotExist()); // summaries carry metrics only

        // deleting the strategy keeps the backtest and its copy of the definition
        mvc.perform(delete("/api/v1/strategies/" + sid).header("Authorization", auth)).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/backtests/" + id).header("Authorization", auth))
            .andExpect(jsonPath("$.strategyId").doesNotExist()).andExpect(jsonPath("$.definition.riskPct").value(1));
    }

    @Test
    void costsCanBeGivenAndAreChecked() throws Exception {
        String sid = strategy(auth);
        postJson("/api/v1/backtests", "{\"strategyId\":\"" + sid + "\",\"symbol\":\"BTCUSD\",\"bars\":500,"
                + "\"costs\":{\"spread\":0,\"slippage\":0,\"commissionPerLot\":0}}", auth)
            .andExpect(status().isCreated()).andExpect(jsonPath("$.metrics.commission").value("0.00"));
        postJson("/api/v1/backtests", "{\"strategyId\":\"" + sid + "\",\"symbol\":\"BTCUSD\",\"bars\":500,"
                + "\"costs\":{\"spread\":-1,\"slippage\":0,\"commissionPerLot\":0}}", auth)
            .andExpect(status().isBadRequest());
        postJson("/api/v1/backtests", "{\"strategyId\":\"" + sid + "\",\"symbol\":\"BTCUSD\",\"bars\":50}", auth)
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("bars: between 300 and 5000"));
    }

    @Test
    void noDataOrTooLittleIsRefusedNotInvented() throws Exception {
        String sid = strategy(auth);
        postJson("/api/v1/backtests", "{\"strategyId\":\"" + sid + "\",\"symbol\":\"NAS100\"}", auth)
            .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("NO_MARKET_DATA"));
        postJson("/api/v1/backtests", "{\"strategyId\":\"" + sid + "\",\"symbol\":\"ETHUSD\"}", auth)
            .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("INSUFFICIENT_HISTORY"))
            .andExpect(jsonPath("$.message").value("Only 120 complete bars are available; a backtest needs at least 300."));
        postJson("/api/v1/backtests", "{\"symbol\":\"BTCUSD\"}", auth).andExpect(status().isBadRequest()); // no strategy
    }

    @Test
    void strategiesAndBacktestsArePrivate() throws Exception {
        String sid = strategy(auth);
        String id = JsonPath.read(postJson("/api/v1/backtests", "{\"strategyId\":\"" + sid + "\",\"symbol\":\"BTCUSD\",\"bars\":500}", auth)
            .andReturn().getResponse().getContentAsString(), "$.id");
        String other = TestAuth.newUserBearer(mvc);
        mvc.perform(get("/api/v1/strategies").header("Authorization", other)).andExpect(jsonPath("$.total").value(0));
        mvc.perform(get("/api/v1/backtests").header("Authorization", other)).andExpect(jsonPath("$.total").value(0));
        mvc.perform(get("/api/v1/backtests/" + id).header("Authorization", other)).andExpect(status().isNotFound());
        mvc.perform(delete("/api/v1/strategies/" + sid).header("Authorization", other)).andExpect(status().isNotFound());
        postJson("/api/v1/backtests", "{\"strategyId\":\"" + sid + "\",\"symbol\":\"BTCUSD\"}", other).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/strategies")).andExpect(status().isUnauthorized());
    }
}
