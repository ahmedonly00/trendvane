package com.trendvane.instrument;

import java.math.BigDecimal;

/** Tradable instrument and its contract specification (read-only reference data). */
public record Instrument(String symbol, String assetClass, String displayName, BigDecimal pipSize, int pricePrecision,
                         BigDecimal contractSize, BigDecimal minLot, BigDecimal lotStep, BigDecimal maxLot,
                         String quoteCurrency, String provider, String providerSymbol, boolean enabled) {
}
