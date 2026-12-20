package com.trendvane.shared;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The wall clock as a bean, so time-of-week rules (market hours) can be tested at any moment. Only those rules read it;
 * price freshness uses the real time. trendvane.clock.fixed pins it (the test profile does, so tests pass on weekends).
 */
@Configuration
class ClockConfig {

    @Bean
    Clock clock(@Value("${trendvane.clock.fixed:}") String fixed) {
        return fixed.isBlank() ? Clock.systemUTC() : Clock.fixed(Instant.parse(fixed), ZoneOffset.UTC);
    }
}
