package com.trendvane.shared;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "trendvane")
public record TrendvaneProperties(String baseUrl, List<String> corsOrigins, String mailFrom, List<String> adminEmails, @jakarta.validation.Valid Jwt jwt) {

    public TrendvaneProperties {
        adminEmails = adminEmails == null ? List.of() : adminEmails.stream().map(String::toLowerCase).toList();
    }

    public record Jwt(@NotBlank @Size(min = 32, message = "JWT_SECRET must be at least 32 characters") String secret,
                      Duration accessTtl, Duration refreshTtl) {
    }
}
