package com.showseat.ratelimit;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Token bucket rate limiter, implemented from scratch (no Bucket4j).
 *
 * <p>The algorithm lives in {@code scripts/token_bucket.lua} and runs inside Redis. A Lua script is
 * executed atomically, which is what makes the read-refill-consume sequence safe when thousands of
 * requests arrive at once. Doing it as separate GET/SET calls from Java would be a race condition.
 */
@Component
public class RedisTokenBucketRateLimiter implements RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RedisTokenBucketRateLimiter.class);

    private final StringRedisTemplate redis;
    private final DefaultRedisScript<List> script;

    public RedisTokenBucketRateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
        this.script = new DefaultRedisScript<>();
        this.script.setLocation(new ClassPathResource("scripts/token_bucket.lua"));
        this.script.setResultType(List.class);
    }

    @Override
    @SuppressWarnings("unchecked")
    public RateLimitResult tryConsume(String key, int capacity, double refillPerSecond) {
        try {
            List<Long> result = (List<Long>) redis.execute(
                    script, List.of(key), String.valueOf(capacity), String.valueOf(refillPerSecond), "1");
            if (result == null || result.size() < 3) {
                return RateLimitResult.unlimited(capacity);
            }
            return new RateLimitResult(result.get(0) == 1L, result.get(1), result.get(2));
        } catch (DataAccessException ex) {
            // Fail open: a Redis outage must not take booking down. Seat integrity is still
            // protected by the database, so the worst case is losing bot protection for a while.
            log.warn("Rate limiter unavailable, allowing request: {}", ex.getMessage());
            return RateLimitResult.unlimited(capacity);
        }
    }
}
