package com.trendvane.alert;

import java.time.Duration;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Checks price alerts every 30 s; a Redis lock keeps one instance checking. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "trendvane.alerts.jobs-enabled", havingValue = "true", matchIfMissing = true)
class AlertJobs {

    private final AlertService alerts;
    private final StringRedisTemplate redis;
    private final String node = UUID.randomUUID().toString();

    AlertJobs(AlertService alerts, StringRedisTemplate redis) {
        this.alerts = alerts;
        this.redis = redis;
    }

    @Scheduled(fixedDelay = 30_000, initialDelay = 20_000)
    void check() {
        if (Boolean.TRUE.equals(redis.opsForValue().setIfAbsent("lock:alerts", node, Duration.ofSeconds(25)))) alerts.evaluate();
    }
}
