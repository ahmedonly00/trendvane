package com.trendvane.trading;

import java.math.BigDecimal;

public record RiskProfile(BigDecimal maxRiskPctPerTrade, BigDecimal maxLot, int maxOpenPositions,
                          BigDecimal maxExposurePctPerInstrument, BigDecimal maxDailyLossPct, boolean killSwitch) {
}
