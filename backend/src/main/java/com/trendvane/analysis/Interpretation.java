package com.trendvane.analysis;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.util.List;

/** The only thing the LLM produces: prose about engine facts. Also the structured-output schema sent to the model. */
public record Interpretation(
    @JsonPropertyDescription("Two or three sentences, at most 400 characters.") String summary,
    @JsonPropertyDescription("What the trend and structure facts say.") String trendNarrative,
    @JsonPropertyDescription("The setup, or why there is no trade.") String setupNarrative,
    @JsonPropertyDescription("The bullish scenario from FACTS.scenarios.") String bullishScenario,
    @JsonPropertyDescription("The bearish scenario from FACTS.scenarios.") String bearishScenario,
    @JsonPropertyDescription("Main risks to this view.") List<String> risks,
    @JsonPropertyDescription("Limitations of this analysis.") List<String> limitations) {

    String allText() {
        return String.join("\n", summary, trendNarrative, setupNarrative, bullishScenario, bearishScenario,
            String.join("\n", risks == null ? List.of() : risks), String.join("\n", limitations == null ? List.of() : limitations));
    }
}
