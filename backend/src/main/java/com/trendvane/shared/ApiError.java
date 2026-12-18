package com.trendvane.shared;

import java.util.Map;

/** The single error shape returned by every endpoint. */
public record ApiError(String code, String message, Map<String, Object> details, String traceId) {
}
