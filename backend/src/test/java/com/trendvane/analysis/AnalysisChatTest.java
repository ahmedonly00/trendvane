package com.trendvane.analysis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.notNull;
import static org.mockito.Mockito.never;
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
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@IntegrationTest
class AnalysisChatTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean MarketDataService market;
    @MockitoBean LlmClient llm;
    String auth;
    String id;

    @BeforeEach
    void setUp() throws Exception {
        var bars = Fixtures.hourly(300, Fixtures.UP);
        when(market.series(any(), any(), anyInt())).thenAnswer(inv -> new CandleSeries(inv.getArgument(0),
            inv.getArgument(1), "BINANCE", Instant.now(), DataStatus.LIVE, null, bars));
        when(market.quote(any())).thenReturn(Optional.of(Fixtures.quote(bars.getLast().close().doubleValue())));
        when(llm.interpret(anyString(), any())).thenReturn(Optional.empty());
        auth = TestAuth.newUserBearer(mvc);
        id = JsonPath.read(mvc.perform(post("/api/v1/analyses").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
            .content("{\"symbol\":\"BTCUSD\",\"timeframe\":\"H1\"}")).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private ResultActions ask(String token, String question) throws Exception {
        return mvc.perform(post("/api/v1/analyses/" + id + "/messages").header("Authorization", token)
            .contentType(MediaType.APPLICATION_JSON).content("{\"question\":\"" + question + "\"}"));
    }

    private static Optional<LlmClient.ChatReply> reply(String text) {
        return Optional.of(new LlmClient.ChatReply(text, "claude-haiku-5-5", 900, 80));
    }

    @Test
    void withoutAModelQuestionsAreNotOffered() throws Exception {
        mvc.perform(get("/api/v1/analyses/" + id + "/messages").header("Authorization", auth))
            .andExpect(jsonPath("$.available").value(false)).andExpect(jsonPath("$.messages.length()").value(0));
        ask(auth, "Why no trade?").andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("AI_UNAVAILABLE"));
    }

    @Test
    void answersAreStoredInOrderAndTheHistoryIsSentBack() throws Exception {
        when(llm.available()).thenReturn(true);
        when(llm.answer(anyString(), anyList(), eq("Why is the bias bullish?"), isNull())).thenReturn(reply("Price is above the EMA200 on both timeframes."));
        when(llm.answer(anyString(), anyList(), eq("And the risk?"), isNull())).thenReturn(reply("Levels can fail; price can gap through a stop."));

        ask(auth, "Why is the bias bullish?").andExpect(status().isOk())
            .andExpect(jsonPath("$.questionsLeft").value(AnalysisChatService.MAX_QUESTIONS - 1))
            .andExpect(jsonPath("$.messages[0].role").value("USER"))
            .andExpect(jsonPath("$.messages[1].role").value("ASSISTANT"))
            .andExpect(jsonPath("$.messages[1].model").value("claude-haiku-5-5"));
        ask(auth, "And the risk?").andExpect(jsonPath("$.messages.length()").value(4))
            .andExpect(jsonPath("$.messages[3].content").value("Levels can fail; price can gap through a stop."));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<LlmClient.Turn>> history = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<String> context = ArgumentCaptor.forClass(String.class);
        verify(llm).answer(context.capture(), history.capture(), eq("And the risk?"), isNull());
        assertThat(history.getValue()).extracting(LlmClient.Turn::fromUser).containsExactly(true, false);
        assertThat(context.getValue()).contains("\"facts\"", "\"explanationShown\"", "\"dataAsOf\"");

        String other = TestAuth.newUserBearer(mvc);
        mvc.perform(get("/api/v1/analyses/" + id + "/messages").header("Authorization", other)).andExpect(status().isNotFound());
        ask(other, "Why?").andExpect(status().isNotFound());
    }

    @Test
    void inventedNumbersAreRetriedOnceThenRefusedAndNothingIsStored() throws Exception {
        when(llm.available()).thenReturn(true);
        when(llm.answer(anyString(), anyList(), anyString(), any())).thenReturn(reply("It will reach 99999.99 by Friday."));
        ask(auth, "Where will it go?").andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("ANSWER_REJECTED"));
        verify(llm).answer(anyString(), anyList(), anyString(), isNull());
        verify(llm).answer(anyString(), anyList(), anyString(), notNull());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM analysis_messages WHERE analysis_id = ?::uuid", Long.class, id)).isZero();
    }

    @Test
    void numbersFromTheTimestampsAreNotAllowed() throws Exception {
        when(llm.available()).thenReturn(true);
        String created = JsonPath.read(mvc.perform(get("/api/v1/analyses/" + id).header("Authorization", auth))
            .andReturn().getResponse().getContentAsString(), "$.createdAt");
        String year = created.substring(0, 4); // in the context Claude sees, never in the facts
        when(llm.answer(anyString(), anyList(), anyString(), any())).thenReturn(reply("Price could reach " + year + "."));
        ask(auth, "Where next?").andExpect(status().isUnprocessableContent());
    }

    @Test
    void providerFailureIsReportedAndNothingIsStored() throws Exception {
        when(llm.available()).thenReturn(true);
        when(llm.answer(anyString(), anyList(), anyString(), any())).thenReturn(Optional.empty());
        ask(auth, "Why?").andExpect(status().isServiceUnavailable());
        verify(llm, times(1)).answer(anyString(), anyList(), anyString(), any());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM analysis_messages WHERE analysis_id = ?::uuid", Long.class, id)).isZero();
    }

    @Test
    void questionsAreValidatedAndCapped() throws Exception {
        when(llm.available()).thenReturn(true);
        ask(auth, " ").andExpect(status().isBadRequest());
        ask(auth, "x".repeat(501)).andExpect(status().isBadRequest());
        jdbc.update("INSERT INTO analysis_messages (analysis_id, role, content) SELECT ?::uuid, 'USER', 'q' FROM generate_series(1, ?)",
            id, AnalysisChatService.MAX_QUESTIONS);
        ask(auth, "One more?").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CHAT_LIMIT"));
        mvc.perform(get("/api/v1/analyses/" + id + "/messages").header("Authorization", auth)).andExpect(jsonPath("$.questionsLeft").value(0));
        verify(llm, never()).answer(anyString(), anyList(), anyString(), any());
    }
}
