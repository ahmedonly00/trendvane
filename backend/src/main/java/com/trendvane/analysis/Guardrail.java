package com.trendvane.analysis;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Rejects model prose containing any number that is not copied from FACTS, or promissory language. */
final class Guardrail {

    private static final Pattern NUMBER = Pattern.compile("-?\\d+(?:[.,]\\d+)*");
    private static final List<String> BANNED = List.of("guarantee", "risk-free", "risk free", "certain to", "100%", "sure thing", "can't lose", "cannot lose");
    // Indicator periods and timeframe digits appear in names ("EMA200", "RSI14", "M15"): they are labels, not prices.
    private static final Set<String> LABEL_NUMBERS = Set.of("12", "14", "15", "20", "26", "30", "50", "200");

    private Guardrail() {
    }

    /** Empty list means the text passed. */
    static List<String> violations(Interpretation in, String factsJson) {
        List<String> out = new ArrayList<>();
        if (in == null || blank(in.summary()) || blank(in.setupNarrative())) {
            out.add("missing required fields");
            return out;
        }
        if (in.summary().length() > 400) out.add("summary longer than 400 characters");
        out.addAll(textViolations(in.allText(), factsJson));
        return out;
    }

    /** Numbers not copied from factsJson and promissory phrases in free text. */
    static List<String> textViolations(String text, String factsJson) {
        List<String> out = new ArrayList<>();
        Set<String> allowed = numbersIn(factsJson);
        Matcher m = NUMBER.matcher(text);
        while (m.find()) {
            String n = normalise(m.group());
            if (allowed.contains(n) || LABEL_NUMBERS.contains(n) || isSmallInt(n)) continue;
            out.add("number not in FACTS: " + m.group());
        }
        String lower = text.toLowerCase(Locale.ROOT);
        for (String b : BANNED) if (lower.contains(b)) out.add("banned phrase: " + b);
        return out;
    }

    private static Set<String> numbersIn(String facts) {
        Set<String> s = new HashSet<>();
        Matcher m = NUMBER.matcher(facts);
        while (m.find()) {
            String n = normalise(m.group());
            s.add(n);
            if (n.startsWith("-")) s.add(n.substring(1)); // "a histogram of -0.0002" may be written as "0.0002 below zero"
        }
        return s;
    }

    /** Thousands separators removed ("47,044.04" == "47044.04"); a lone comma is a decimal comma. */
    static String normalise(String raw) {
        String n = raw;
        if (n.contains(",") && n.contains(".")) n = n.replace(",", "");
        else if (n.matches("-?\\d{1,3}(,\\d{3})+")) n = n.replace(",", "");
        else n = n.replace(',', '.');
        return n;
    }

    private static boolean isSmallInt(String n) {
        return n.matches("\\d") || n.equals("10");
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
