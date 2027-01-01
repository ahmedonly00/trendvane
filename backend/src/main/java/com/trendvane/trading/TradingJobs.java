package com.trendvane.trading;

import java.time.Duration;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Stop/target marking every 5 s and ledger reconciliation every 5 min. A Redis lock keeps one instance acting. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "trendvane.trading.jobs-enabled", havingValue = "true", matchIfMissing = true)
class TradingJobs {

    private final TradingService trading;
    private final StringRedisTemplate redis;
    private final String node = UUID.randomUUID().toString();

    TradingJobs(TradingService trading, StringRedisTemplate redis) {
        this.trading = trading;
        this.redis = redis;
    }

    @Scheduled(fixedDelay = 5_000, initialDelay = 10_000)
    void mark() {
        if (Boolean.TRUE.equals(redis.opsForValue().setIfAbsent("lock:marking", node, Duration.ofSeconds(4)))) {
            trading.triggerPending(); // first, so a position opened now is marked in the same round
            trading.markAll();
        }
    }

    @Scheduled(fixedDelay = 300_000, initialDelay = 60_000)
    void reconcile() {
        if (Boolean.TRUE.equals(redis.opsForValue().setIfAbsent("lock:reconcile", node, Duration.ofSeconds(240)))) trading.reconcile();
    }
}
