package com.trendvane.analysis;

import com.trendvane.shared.ApiException;
import com.trendvane.shared.RateLimiter;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Follow-up questions about one stored analysis. Answers come only from that analysis and pass the number guardrail. */
@Service
public class AnalysisChatService {

    public static final int MAX_QUESTIONS = 20;
    private static final int HISTORY_TURNS = 10;
    private static final Logger log = LoggerFactory.getLogger(AnalysisChatService.class);

    public record MessageDto(long id, String role, String content, String model, Instant createdAt) {
    }

    public record ChatThread(boolean available, int questionsLeft, List<MessageDto> messages) {
    }

    private final AnalysisService analyses;
    private final LlmClient llm;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final RateLimiter rateLimiter;
    private final TransactionTemplate tx;

    AnalysisChatService(AnalysisService analyses, LlmClient llm, JdbcTemplate jdbc, ObjectMapper json, RateLimiter rateLimiter,
                        TransactionTemplate tx) {
        this.analyses = analyses;
        this.llm = llm;
        this.jdbc = jdbc;
        this.json = json;
        this.rateLimiter = rateLimiter;
        this.tx = tx;
    }

    public ChatThread thread(UUID userId, UUID analysisId) {
        analyses.get(userId, analysisId); // 404 unless it is this user's
        return thread(analysisId);
    }

    public ChatThread ask(UUID userId, UUID analysisId, String question) {
        AnalysisService.AnalysisDto a = analyses.get(userId, analysisId);
        String q = question.strip();
        if (!llm.available()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AI_UNAVAILABLE", "Follow-up questions need the AI assistant, which is not configured.");
        }
        List<MessageDto> history = messages(analysisId);
        if (asked(history) >= MAX_QUESTIONS) {
            throw new ApiException(HttpStatus.CONFLICT, "CHAT_LIMIT", "This analysis has reached " + MAX_QUESTIONS + " questions. Run a new analysis for fresh data.");
        }
        rateLimiter.check("chat:" + userId, 30, Duration.ofHours(1));

        Map<String, Object> context = new LinkedHashMap<>();
        context.put("facts", a.facts());
        context.put("explanationShown", a.interpretation());
        context.put("dataAsOf", a.dataAsOf());
        context.put("analysisCreatedAt", a.createdAt());
        String contextJson = json.writeValueAsString(context);
        // Numbers are checked against the analysis only: the timestamps would otherwise allow 20, 56, 2027, ...
        String checkedJson = json.writeValueAsString(List.of(a.facts(), a.interpretation()));
        List<LlmClient.Turn> turns = history.subList(Math.max(0, history.size() - 2 * HISTORY_TURNS), history.size()).stream()
            .map(m -> new LlmClient.Turn("USER".equals(m.role()), m.content())).toList();

        LlmClient.ChatReply reply = null;
        String correction = null;
        for (int attempt = 0; attempt < 2 && reply == null; attempt++) {
            Optional<LlmClient.ChatReply> got = llm.answer(contextJson, turns, q, correction);
            if (got.isEmpty()) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AI_UNAVAILABLE", "The AI assistant did not answer. Try again in a moment.");
            }
            List<String> problems = Guardrail.textViolations(got.get().text(), checkedJson);
            if (got.get().text().length() > 1500) problems.add("answer longer than 1500 characters");
            if (problems.isEmpty()) reply = got.get();
            else {
                log.warn("Guardrail rejected chat answer for analysis {}: {}", analysisId, problems);
                correction = String.join("; ", problems);
            }
        }
        if (reply == null) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "ANSWER_REJECTED",
                "The assistant could not answer using only this analysis's verified numbers. Try rephrasing the question.");
        }
        LlmClient.ChatReply r = reply;
        tx.executeWithoutResult(s -> {
            jdbc.update("INSERT INTO analysis_messages (analysis_id, role, content) VALUES (?, 'USER', ?)", analysisId, q);
            jdbc.update("""
                INSERT INTO analysis_messages (analysis_id, role, content, llm_model, llm_input_tokens, llm_output_tokens)
                VALUES (?, 'ASSISTANT', ?, ?, ?, ?)""", analysisId, r.text(), r.model(), (int) r.inputTokens(), (int) r.outputTokens());
        });
        log.info("analysis chat {} tokens={}/{}", analysisId, r.inputTokens(), r.outputTokens());
        return thread(analysisId);
    }

    private ChatThread thread(UUID analysisId) {
        List<MessageDto> msgs = messages(analysisId);
        return new ChatThread(llm.available(), (int) Math.max(0, MAX_QUESTIONS - asked(msgs)), msgs);
    }

    private List<MessageDto> messages(UUID analysisId) {
        return jdbc.query("SELECT id, role, content, llm_model, created_at FROM analysis_messages WHERE analysis_id = ? ORDER BY id",
            (rs, i) -> new MessageDto(rs.getLong("id"), rs.getString("role"), rs.getString("content"), rs.getString("llm_model"),
                rs.getTimestamp("created_at").toInstant()), analysisId);
    }

    private static long asked(List<MessageDto> msgs) {
        return msgs.stream().filter(m -> "USER".equals(m.role())).count();
    }
}
