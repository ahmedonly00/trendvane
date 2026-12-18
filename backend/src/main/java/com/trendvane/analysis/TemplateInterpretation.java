package com.trendvane.analysis;

import java.util.List;
import java.util.Map;

/** Plain-language summary built only from engine facts; used when the LLM is unavailable or fails the guardrail. */
final class TemplateInterpretation {

    private TemplateInterpretation() {
    }

    @SuppressWarnings("unchecked")
    static Interpretation from(AnalysisEngine.Result r) {
        Map<String, Object> f = r.facts();
        String sym = (String) f.get("symbol"), tf = (String) f.get("timeframe"), htf = (String) f.get("higherTimeframe");
        Map<String, String> trend = (Map<String, String>) f.get("trend");
        Map<String, Object> structure = (Map<String, Object>) f.get("structure");
        String trendText = trend == null ? "Not enough data to assess the trend."
            : "%s bias is %s on %s; the higher timeframe (%s) is %s. Swing structure: %s."
                .formatted(sym, trend.get("timeframeBias"), tf, htf, trend.get("higherTimeframeBias"), structure.get("pattern"));
        String setupText;
        String summary;
        if (r.status() == AnalysisEngine.Status.SETUP) {
            AnalysisEngine.Setup s = r.setup();
            setupText = "%s setup: entry %s, stop %s, first target %s, second target %s (reward-to-risk %s)."
                .formatted(s.direction(), s.entry().toPlainString(), s.stopLoss().toPlainString(),
                    s.takeProfit1().toPlainString(), s.takeProfit2().toPlainString(), s.riskReward().toPlainString());
            summary = "%s %s: rules found a %s setup with a %s rule score.".formatted(sym, tf, s.direction(), s.confluenceBand());
        } else {
            setupText = "No trade: " + String.join(", ", r.noTradeReasons()) + ".";
            summary = "%s %s: no trade under the current rules (%s).".formatted(sym, tf, String.join(", ", r.noTradeReasons()));
        }
        Map<String, Map<String, String>> sc = (Map<String, Map<String, String>>) f.getOrDefault("scenarios", Map.of());
        return new Interpretation(summary, trendText, setupText, scenario(sc.get("bullish")), scenario(sc.get("bearish")),
            List.of("Levels can fail; price can gap through a stop."),
            List.of("Generated from rules without the AI explanation.", "Rule score is uncalibrated, not a probability."));
    }

    private static String scenario(Map<String, String> s) {
        if (s == null) return "No level available for this scenario.";
        return "On %s, the next level is %s; invalidated at %s.".formatted(s.get("trigger"), s.get("target"), s.get("invalidation"));
    }
}
