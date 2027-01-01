package com.trendvane.backtest;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class StrategyValidatorTest {

    static StrategyDefinition.Condition c(String l, String op, String r) {
        return new StrategyDefinition.Condition(l, op, r);
    }

    @Test
    void aSensibleStrategyIsValid() {
        assertThat(StrategyValidator.validate(BacktestEngineTest.LONG)).isEmpty();
        assertThat(StrategyValidator.validate(new StrategyDefinition("D1", List.of(c("rsi14", "lt", "30")), null,
            new StrategyDefinition.StopLoss(new BigDecimal("1.5")), null, new BigDecimal("0.5")))).isEmpty(); // no target is allowed
    }

    @Test
    void everyFieldErrorIsNamed() {
        StrategyDefinition bad = new StrategyDefinition("W1", Collections.nCopies(6, c("price", "above", "30")), List.of(),
            null, new StrategyDefinition.TakeProfit(BigDecimal.ZERO), new BigDecimal("9"));
        List<String> e = StrategyValidator.validate(bad);
        assertThat(e).anyMatch(s -> s.startsWith("timeframe:"))
            .anyMatch(s -> s.equals("entryLong: at most 5 conditions"))
            .anyMatch(s -> s.equals("entryLong[0].left: unknown operand 'price'"))
            .anyMatch(s -> s.startsWith("entryLong[0].op:"))
            .anyMatch(s -> s.startsWith("stopLoss.atrMultiple:"))
            .anyMatch(s -> s.startsWith("takeProfit.rMultiple:"))
            .anyMatch(s -> s.startsWith("riskPct:"));
        assertThat(StrategyValidator.validate(new StrategyDefinition("H1", List.of(), List.of(),
            new StrategyDefinition.StopLoss(BigDecimal.ONE), null, BigDecimal.ONE))).contains("entryLong/entryShort: at least one condition");
        assertThat(StrategyValidator.validate(new StrategyDefinition("H1", List.of(c("30", "gt", "20")), List.of(),
            new StrategyDefinition.StopLoss(BigDecimal.ONE), null, BigDecimal.ONE))).contains("entryLong[0]: compares two constants");
        assertThat(StrategyValidator.validate(null)).containsExactly("definition: required");
    }

    @Test
    void constantsMustBePlainNumbers() {
        assertThat(StrategyValidator.isConstant("30")).isTrue();
        assertThat(StrategyValidator.isConstant("-1.25")).isTrue();
        assertThat(StrategyValidator.isConstant("1e3")).isFalse();
        assertThat(StrategyValidator.isConstant("NaN")).isFalse();
        assertThat(StrategyValidator.isConstant("Infinity")).isFalse();
    }
}
