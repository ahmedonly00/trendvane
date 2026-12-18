package com.trendvane.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class GuardrailTest {

    static final String FACTS = "{\"entry\":\"47044.04\",\"stopLoss\":\"46800.10\",\"rsi14\":\"55.3\",\"macdHistogram\":\"-12.4\"}";

    static Interpretation text(String summary) {
        return new Interpretation(summary, "Trend is up above the EMA200.", "Setup per rules.", "Bullish case.", "Bearish case.",
            List.of("Levels can fail."), List.of("Rule-based."));
    }

    @Test
    void copiedNumbersPassInventedOnesFail() {
        assertThat(Guardrail.violations(text("Entry 47,044.04 with stop 46800.10; RSI 55.3, histogram 12.4 below zero."), FACTS)).isEmpty();
        assertThat(Guardrail.violations(text("Entry 47044.04, target 48000."), FACTS)).containsExactly("number not in FACTS: 48000");
        assertThat(Guardrail.violations(text("Stop near 46800.1"), FACTS)).isNotEmpty(); // rounded is not copied
        assertThat(Guardrail.violations(text("About 3 levels matter on the M15 and RSI(14)."), FACTS)).isEmpty();
    }

    @Test
    void promissoryLanguageAndMissingFieldsFail() {
        assertThat(Guardrail.violations(text("This is a guaranteed winner."), FACTS)).contains("banned phrase: guarantee");
        assertThat(Guardrail.violations(text("100% sure"), FACTS)).isNotEmpty();
        assertThat(Guardrail.violations(new Interpretation(null, null, null, null, null, null, null), FACTS)).isNotEmpty();
        assertThat(Guardrail.violations(text("x".repeat(401)), FACTS)).contains("summary longer than 400 characters");
    }
}
