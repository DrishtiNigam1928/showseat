package com.showseat.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Typed view of the {@code app.*} section of application.yml. */
@ConfigurationProperties(prefix = "app")
public record AppProperties(Jwt jwt, Booking booking, Cors cors, RateLimit rateLimit, Seed seed) {

    public record Jwt(String secret, long expirationMinutes, boolean requireStrongSecret) {}

    public record Booking(long holdSeconds, int maxSeatsPerUser, boolean cleanupEnabled, long cleanupIntervalMs) {}

    public record Cors(List<String> allowedOrigins) {}

    public record RateLimit(boolean trustForwardedHeader) {}

    public record Seed(boolean enabled) {}
}
