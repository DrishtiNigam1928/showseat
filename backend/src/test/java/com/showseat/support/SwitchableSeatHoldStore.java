package com.showseat.support;

import com.showseat.booking.SeatHoldStore;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory stand-in for Redis with the same "first caller wins" semantics as SET NX.
 * Flip {@link #redisDown} to simulate a Redis outage: then every caller is let through, exactly
 * like {@code RedisSeatHoldStore} does when it cannot reach Redis, and only the database can stop a double booking.
 */
public class SwitchableSeatHoldStore implements SeatHoldStore {

    private final ConcurrentHashMap<Long, Long> holds = new ConcurrentHashMap<>();
    public volatile boolean redisDown = false;

    @Override
    public boolean tryAcquire(long seatId, long userId, Duration ttl) {
        if (redisDown) {
            return true;
        }
        return holds.putIfAbsent(seatId, userId) == null;
    }

    @Override
    public void release(long seatId, long userId) {
        holds.remove(seatId, userId);
    }

    public void reset() {
        holds.clear();
        redisDown = false;
    }
}
