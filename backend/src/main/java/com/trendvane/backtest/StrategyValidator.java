package com.trendvane.backtest;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Field-level checks for a strategy definition; an empty list means it is valid. */
final class StrategyValidator {

    static final Set<String> OPS = Set.of("gt", "lt", "crossesAbove", "crossesBelow");
    static final Set<String> TIMEFRAMES = Set.of("M5", "M15", "M30", "H1", "H4", "D1");
    static final int MAX_CONDITIONS = 5;

    private StrategyValidator() {
    }

    static List<String> validate(StrategyDefinition d) {
        List<String> errors = new ArrayList<>();
        if (d == null) return List.of("definition: required");
        if (d.timeframe() == null || !TIMEFRAMES.contains(d.timeframe())) errors.add("timeframe: one of " + TIMEFRAMES);
        if (d.longs().isEmpty() && d.shorts().isEmpty()) errors.add("entryLong/entryShort: at least one condition");
        side("entryLong", d.longs(), errors);
        side("entryShort", d.shorts(), errors);
        if (d.stopLoss() == null || !between(d.stopLoss().atrMultiple(), "0.1", "20")) {
            errors.add("stopLoss.atrMultiple: required, between 0.1 and 20");
        }
        if (d.takeProfit() != null && !between(d.takeProfit().rMultiple(), "0.1", "50")) {
            errors.add("takeProfit.rMultiple: between 0.1 and 50");
        }
        if (!between(d.riskPct(), "0.01", "5")) errors.add("riskPct: required, between 0.01 and 5");
        return errors;
    }

    private static void side(String name, List<StrategyDefinition.Condition> cs, List<String> errors) {
        if (cs.size() > MAX_CONDITIONS) errors.add(name + ": at most " + MAX_CONDITIONS + " conditions");
        for (int i = 0; i < cs.size(); i++) {
            StrategyDefinition.Condition c = cs.get(i);
            String at = name + "[" + i + "]";
            if (c == null) {
                errors.add(at + ": required");
                continue;
            }
            operand(at + ".left", c.left(), errors);
            operand(at + ".right", c.right(), errors);
            if (c.op() == null || !OPS.contains(c.op())) errors.add(at + ".op: one of " + OPS);
            if (isConstant(c.left()) && isConstant(c.right())) errors.add(at + ": compares two constants");
        }
    }

    private static void operand(String at, String v, List<String> errors) {
        if (v == null || v.isBlank()) errors.add(at + ": required");
        else if (!Operands.NAMES.contains(v) && !isConstant(v)) errors.add(at + ": unknown operand '" + v + "'");
    }

    static boolean isConstant(String v) {
        if (v == null) return false;
        try {
            return Double.isFinite(Double.parseDouble(v)) && v.matches("-?\\d+(\\.\\d+)?");
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static boolean between(BigDecimal v, String min, String max) {
        return v != null && v.compareTo(new BigDecimal(min)) >= 0 && v.compareTo(new BigDecimal(max)) <= 0;
    }
}
