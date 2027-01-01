package com.trendvane.backtest;

import java.math.BigDecimal;
import java.util.List;

/**
 * Strategy v0: all conditions on a side must hold on the close of a bar to enter that side at the next bar's open.
 * Operands are indicator names (see Operands.NAMES) or numeric constants, e.g. {"left":"rsi14","op":"lt","right":"30"}.
 */
public record StrategyDefinition(String timeframe, List<Condition> entryLong, List<Condition> entryShort,
                                 StopLoss stopLoss, TakeProfit takeProfit, BigDecimal riskPct) {

    public record Condition(String left, String op, String right) {
    }

    /** Stop distance = atrMultiple x ATR(14) on the signal bar. */
    public record StopLoss(BigDecimal atrMultiple) {
    }

    /** Optional; target distance = rMultiple x stop distance. */
    public record TakeProfit(BigDecimal rMultiple) {
    }

    List<Condition> longs() {
        return entryLong == null ? List.of() : entryLong;
    }

    List<Condition> shorts() {
        return entryShort == null ? List.of() : entryShort;
    }
}
