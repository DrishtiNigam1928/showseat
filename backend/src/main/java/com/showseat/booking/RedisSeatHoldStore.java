package com.showseat.booking;

import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

@Component
public class RedisSeatHoldStore implements SeatHoldStore {

    private static final Logger log = LoggerFactory.getLogger(RedisSeatHoldStore.class);

    private final StringRedisTemplate redis;
    private final DefaultRedisScript<Long> releaseScript;

    public RedisSeatHoldStore(StringRedisTemplate redis) {
        this.redis = redis;
        this.releaseScript = new DefaultRedisScript<>();
        this.releaseScript.setLocation(new ClassPathResource("scripts/release_hold.lua"));
        this.releaseScript.setResultType(Long.class);
    }

    static String key(long seatId) {
        return "hold:seat:" + seatId;
    }

    /**
     * Runs {@code SET hold:seat:<id> <userId> NX EX <ttl>}.
     * NX = only set if the key does not exist, EX = auto-delete after ttl seconds. Redis executes the
     * command atomically, so of 500 simultaneous clicks exactly one gets "OK".
     */
    @Override
    public boolean tryAcquire(long seatId, long userId, Duration ttl) {
        try {
            Boolean ok = redis.opsForValue().setIfAbsent(key(seatId), String.valueOf(userId), ttl);
            return Boolean.TRUE.equals(ok);
        } catch (DataAccessException ex) {
            // Redis is down: degrade gracefully. The database constraints still guarantee that
            // only one booking per seat can ever exist, we just lose the cheap early rejection.
            log.warn("Redis unavailable, falling back to database-only seat protection: {}", ex.getMessage());
            return true;
        }
    }

    @Override
    public void release(long seatId, long userId) {
        try {
            redis.execute(releaseScript, List.of(key(seatId)), String.valueOf(userId));
        } catch (DataAccessException ex) {
            // Not fatal: the key expires on its own after the TTL.
            log.warn("Could not release Redis hold for seat {}: {}", seatId, ex.getMessage());
        }
    }
}
