package com.trendvane.analysis;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.StructuredMessageCreateParams;
import java.time.Duration;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Claude adapter. With no API key configured it is disabled and every analysis uses the template. */
@Component
class AnthropicLlmClient implements LlmClient {

    static final String PROMPT_VERSION = "prompt-v2";
    private static final String SYSTEM = """
        You explain a market analysis that software has already computed. Use only the numbers in FACTS, copied \
        exactly as written. Never compute, round, estimate or add any price, percentage, probability or level. \
        If status is NO_TRADE, explain the reasons and do not suggest an entry. Never promise profit or certainty. \
        Do not use the words guarantee, guaranteed, risk-free, certain to, sure thing or 100%, not even in a negative \
        sentence such as "no guarantee": a disclaimer is shown separately, and text containing them is rejected. \
        The confluence score is an uncalibrated rule score, not a probability. Plain English for a retail trader. \
        Return JSON matching the schema.""";
    private static final Logger log = LoggerFactory.getLogger(AnthropicLlmClient.class);

    private final AnthropicClient client;
    private final String model;

    AnthropicLlmClient(@Value("${trendvane.ai.api-key:}") String apiKey, @Value("${trendvane.ai.model:claude-haiku-5-5}") String model) {
        this.model = model;
        this.client = apiKey.isBlank() ? null
            : AnthropicOkHttpClient.builder().apiKey(apiKey).timeout(Duration.ofSeconds(20)).maxRetries(1).build();
    }

    @Override
    public Optional<Reply> interpret(String factsJson, String correction) {
        if (client == null) return Optional.empty();
        String user = "FACTS:\n" + factsJson + (correction == null ? "" : "\n\nYour previous answer was rejected: " + correction
            + ". Fix this and use only numbers copied from FACTS.");
        StructuredMessageCreateParams<Interpretation> params = MessageCreateParams.builder()
            .model(model)
            .maxTokens(4000L)
            .system(SYSTEM)
            .outputConfig(Interpretation.class)
            .addUserMessage(user)
            .build();
        try {
            var msg = client.messages().create(params);
            Interpretation in = msg.content().stream().flatMap(b -> b.text().stream()).map(t -> t.text()).findFirst().orElse(null);
            if (in == null) return Optional.empty();
            return Optional.of(new Reply(in, model, msg.usage().inputTokens(), msg.usage().outputTokens()));
        } catch (RuntimeException e) {
            // Never surface provider errors to users; the template fallback keeps the analysis usable.
            log.warn("LLM call failed: {}", e.toString());
            return Optional.empty();
        }
    }
}
