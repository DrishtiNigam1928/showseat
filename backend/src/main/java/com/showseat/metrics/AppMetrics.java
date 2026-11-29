package com.showseat.metrics;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * The business numbers worth watching, exported at /actuator/prometheus:
 * <ul>
 *   <li>{@code showseat_holds_total{result="won|lost"}}: seat-hold attempts that got / lost the seat</li>
 *   <li>{@code showseat_holds_expired_total}: holds released because nobody paid in time</li>
 *   <li>{@code showseat_bookings_confirmed_total}: paid and confirmed tickets</li>
 *   <li>{@code showseat_ratelimit_rejected_total{rule="..."}}: requests answered with 429</li>
 * </ul>
 * During the load test, "won" should equal the number of hot seats and everything else lands in "lost".
 */
@Component
public class AppMetrics {

    private final MeterRegistry registry;

    public AppMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void holdWon() {
        registry.counter("showseat.holds", "result", "won").increment();
    }

    public void holdLost() {
        registry.counter("showseat.holds", "result", "lost").increment();
    }

    public void holdsExpired(int count) {
        registry.counter("showseat.holds.expired").increment(count);
    }

    public void bookingConfirmed() {
        registry.counter("showseat.bookings.confirmed").increment();
    }

    public void rateLimited(String rule) {
        registry.counter("showseat.ratelimit.rejected", "rule", rule).increment();
    }
}
