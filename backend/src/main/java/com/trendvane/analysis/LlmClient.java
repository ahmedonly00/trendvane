package com.trendvane.analysis;

import java.util.Optional;

/** Port to the language model. Empty when no model is configured or the call failed; callers then use the template. */
public interface LlmClient {

    record Reply(Interpretation interpretation, String model, long inputTokens, long outputTokens) {
    }

    Optional<Reply> interpret(String factsJson, String correction);

    record Turn(boolean fromUser, String text) {
    }

    record ChatReply(String text, String model, long inputTokens, long outputTokens) {
    }

    /** False when no model is configured: follow-up questions are then not offered. */
    boolean available();

    /** Answers a follow-up question using only contextJson; empty when the call failed. */
    Optional<ChatReply> answer(String contextJson, java.util.List<Turn> history, String question, String correction);
}
