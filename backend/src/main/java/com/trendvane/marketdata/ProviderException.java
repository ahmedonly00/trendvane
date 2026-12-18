package com.trendvane.marketdata;

/** Vendor unreachable, unauthorised, rate-limited or returned unusable data. */
class ProviderException extends RuntimeException {
    ProviderException(String message, Throwable cause) {
        super(message, cause);
    }

    ProviderException(String message) {
        super(message);
    }
}
