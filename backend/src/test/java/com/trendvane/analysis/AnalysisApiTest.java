package com.trendvane.analysis;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.trendvane.IntegrationTest;
import com.trendvane.TestAuth;
import com.trendvane.marketdata.CandleSeries;
import com.trendvane.marketdata.DataStatus;
import com.trendvane.marketdata.MarketDataService;
import com.trendvane.marketdata.Timeframe;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@IntegrationTest
class AnalysisApiTest {

    @Autowired MockMvc mvc;
    @MockitoBean MarketDataService market;
    @MockitoBean LlmClient llm;
    String auth;

    static final String BODY = "{\"symbol\":\"BTCUSD\",\"timeframe\":\"H1\"}";

    @BeforeEach
    void setUp() throws Exception {
        var bars = Fixtures.hourly(300, Fixtures.UP);
        when(market.series(any(), any(), anyInt())).thenAnswer(inv -> new CandleSeries(inv.getArgument(0),
            inv.getArgument(1), "BINANCE", Instant.now(), DataStatus.LIVE, null, bars));
        when(market.series(org.mockito.ArgumentMatchers.eq("EURUSD"), any(), anyInt())).thenReturn(
            new CandleSeries("EURUSD", Timeframe.H1, "NONE", null, DataStatus.UNAVAILABLE, "No provider", List.of()));
        when(market.quote(any())).thenReturn(Optional.of(Fixtures.quote(bars.getLast().close().doubleValue())));
        auth = TestAuth.newUserBearer(mvc);
    }

    private org.springframework.test.web.servlet.ResultActions create(String body) throws Exception {
        return mvc.perform(post("/api/v1/analyses").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    @Test
    void noModelMeansTemplateInterpretation() throws Exception {
        when(llm.interpret(anyString(), any())).thenReturn(Optional.empty());
        create(BODY).andExpect(status().isCreated())
            .andExpect(jsonPath("$.interpretationSource").value("TEMPLATE"))
            .andExpect(jsonPath("$.engineVersion").value("ta-1.0.0"))
            .andExpect(jsonPath("$.dataSource").value("BINANCE"))
            .andExpect(jsonPath("$.facts.trend.timeframeBias").value("BULLISH"))
            .andExpect(jsonPath("$.interpretation.summary").isString())
            .andExpect(jsonPath("$.disclaimer").value("Educational analysis, not investment advice."));
    }

    @Test
    void inventedNumbersAreRetriedOnceThenReplacedByTemplate() throws Exception {
        var bad = new LlmClient.Reply(GuardrailTest.text("Price will reach 99999.99 soon."), "claude-haiku-5-5", 100, 50);
        when(llm.interpret(anyString(), any())).thenReturn(Optional.of(bad));
        create(BODY).andExpect(jsonPath("$.interpretationSource").value("TEMPLATE"))
            .andExpect(jsonPath("$.model").doesNotExist());
        verify(llm, times(2)).interpret(anyString(), any());
    }

    @Test
    void validModelOutputIsStoredAndOwnedByItsUser() throws Exception {
        var good = new LlmClient.Reply(GuardrailTest.text("Uptrend; rules evaluated the pullback."), "claude-haiku-5-5", 1200, 300);
        when(llm.interpret(anyString(), isNull())).thenReturn(Optional.of(good));
        String body = create(BODY).andExpect(jsonPath("$.interpretationSource").value("LLM"))
            .andExpect(jsonPath("$.model").value("claude-haiku-5-5"))
            .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.id");
        mvc.perform(get("/api/v1/analyses/" + id).header("Authorization", auth)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/analyses").header("Authorization", auth)).andExpect(jsonPath("$.length()").value(1));
        String other = TestAuth.newUserBearer(mvc);
        mvc.perform(get("/api/v1/analyses/" + id).header("Authorization", other)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/analyses").header("Authorization", other)).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void noMarketDataMeansNoAnalysis() throws Exception {
        create("{\"symbol\":\"EURUSD\",\"timeframe\":\"H1\"}").andExpect(status().isUnprocessableContent())
            .andExpect(jsonPath("$.code").value("DATA_UNAVAILABLE"));
        create("{\"symbol\":\"BTCUSD\",\"timeframe\":\"Y1\"}").andExpect(status().isBadRequest());
        verify(llm, times(0)).interpret(anyString(), any());
    }
}
