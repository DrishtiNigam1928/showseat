package com.showseat.ratelimit;

public interface RateLimiter {

    /**
     * Try to take one token from the bucket identified by {@code key}.
     *
     * @param capacity        max tokens in the bucket
     * @param refillPerSecond tokens added per second
     */
    RateLimitResult tryConsume(String key, int capacity, double refillPerSecond);
}
