package com.trendvane.analysis;

import java.util.Optional;

/** Port to the language model. Empty when no model is configured or the call failed; callers then use the template. */
public interface LlmClient {

    record Reply(Interpretation interpretation, String model, long inputTokens, long outputTokens) {
    }

    Optional<Reply> interpret(String factsJson, String correction);
}
