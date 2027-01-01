package com.trendvane.marketdata;

/** Honest data labelling shown on every market-derived payload. */
public enum DataStatus {
    /** Provider responded recently and the newest bar is current. */
    LIVE,
    /** Data exists but is old: market closed or provider temporarily failing. */
    STALE,
    /** No provider configured/reachable and no stored data. Nothing is invented. */
    UNAVAILABLE,
    /** Market closed (weekend, see MarketHours): prices are the provider's latest values and cannot be traded. */
    CLOSED
}
