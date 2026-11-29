package com.showseat.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Logout denylist in Redis: {@code SET jwt:revoked:<jti> 1 EX <seconds until the token expires>}.
 * The TTL means the list cleans itself up, it never grows beyond the tokens that are still valid.
 *
 * Fails open if Redis is down (same policy as the seat holds and the rate limiter): the app keeps
 * working, and a logged-out token simply stays valid until it expires on its own.
 */
@Component
public class RedisTokenRevocationStore implements TokenRevocationStore {

    private static final Logger log = LoggerFactory.getLogger(RedisTokenRevocationStore.class);

    private final StringRedisTemplate redis;
    private final Clock clock;

    public RedisTokenRevocationStore(StringRedisTemplate redis, Clock clock) {
        this.redis = redis;
        this.clock = clock;
    }

    static String key(String tokenId) {
        return "jwt:revoked:" + tokenId;
    }

    @Override
    public void revoke(String tokenId, Instant expiresAt) {
        Duration ttl = Duration.between(clock.instant(), expiresAt);
        if (ttl.isNegative() || ttl.isZero()) {
            return; // already expired, nothing to block
        }
        try {
            redis.opsForValue().set(key(tokenId), "1", ttl);
        } catch (DataAccessException ex) {
            log.warn("Could not record logout in Redis; the token stays valid until it expires: {}", ex.getMessage());
        }
    }

    @Override
    public boolean isRevoked(String tokenId) {
        try {
            return Boolean.TRUE.equals(redis.hasKey(key(tokenId)));
        } catch (DataAccessException ex) {
            log.warn("Redis unavailable, skipping revocation check: {}", ex.getMessage());
            return false;
        }
    }
}
