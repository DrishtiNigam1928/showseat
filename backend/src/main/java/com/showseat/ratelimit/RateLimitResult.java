package com.showseat.ratelimit;

public record RateLimitResult(boolean allowed, long remaining, long retryAfterMillis) {

    public static RateLimitResult unlimited(int capacity) {
        return new RateLimitResult(true, capacity, 0);
    }
}
