package com.trendvane.shared;

import java.time.Duration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Fixed-window counter in Redis. Shared across instances. */
@Component
public class RateLimiter {

    private final StringRedisTemplate redis;

    public RateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** Throws 429 RATE_LIMITED when more than {@code limit} hits occur for {@code key} within {@code window}. */
    public void check(String key, int limit, Duration window) {
        String k = "rl:" + key;
        Long n = redis.opsForValue().increment(k);
        if (n != null && n == 1L) {
            redis.expire(k, window);
        }
        if (n != null && n > limit) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many requests, try again later");
        }
    }
}
