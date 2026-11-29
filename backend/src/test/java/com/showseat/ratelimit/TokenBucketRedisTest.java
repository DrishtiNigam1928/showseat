package com.showseat.ratelimit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Runs the real Lua token bucket against a real Redis. Skipped automatically when no Redis is
 * reachable (set REDIS_HOST / REDIS_PORT, default localhost:6379). Start one with:
 * {@code docker run --rm -p 6379:6379 redis:7-alpine}
 */
class TokenBucketRedisTest {

    private static LettuceConnectionFactory factory;
    private static RedisTokenBucketRateLimiter limiter;

    @BeforeAll
    static void connect() {
        String host = System.getenv().getOrDefault("REDIS_HOST", "localhost");
        int port = Integer.parseInt(System.getenv().getOrDefault("REDIS_PORT", "6379"));
        boolean reachable;
        try {
            factory = new LettuceConnectionFactory(new RedisStandaloneConfiguration(host, port));
            factory.afterPropertiesSet();
            StringRedisTemplate template = new StringRedisTemplate(factory);
            template.afterPropertiesSet();
            template.getConnectionFactory().getConnection().ping();
            limiter = new RedisTokenBucketRateLimiter(template);
            reachable = true;
        } catch (Exception e) {
            reachable = false;
        }
        assumeTrue(reachable, "No Redis at " + host + ":" + port + ", skipping token bucket tests");
    }

    @AfterAll
    static void close() {
        if (factory != null) {
            factory.destroy();
        }
    }

    private static String freshKey() {
        return "test:rl:" + UUID.randomUUID();
    }

    @Test
    void allowsTheBurstThenRejectsWithARetryTime() {
        String key = freshKey();
        for (int i = 0; i < 5; i++) {
            assertTrue(limiter.tryConsume(key, 5, 1).allowed(), "request " + (i + 1) + " is inside the burst");
        }
        RateLimitResult denied = limiter.tryConsume(key, 5, 1);
        assertFalse(denied.allowed());
        assertTrue(denied.retryAfterMillis() > 0 && denied.retryAfterMillis() <= 1000);
    }

    @Test
    void refillsOverTime() throws Exception {
        String key = freshKey();
        for (int i = 0; i < 3; i++) {
            limiter.tryConsume(key, 3, 10); // drain
        }
        assertFalse(limiter.tryConsume(key, 3, 10).allowed());
        Thread.sleep(350); // 10 tokens/s -> ~3 tokens back
        assertTrue(limiter.tryConsume(key, 3, 10).allowed());
    }

    @Test
    void differentClientsHaveIndependentBuckets() {
        String a = freshKey();
        String b = freshKey();
        assertTrue(limiter.tryConsume(a, 1, 0.001).allowed());
        assertFalse(limiter.tryConsume(a, 1, 0.001).allowed());
        assertTrue(limiter.tryConsume(b, 1, 0.001).allowed());
    }

    @Test
    void isAtomicUnderConcurrency() throws Exception {
        String key = freshKey();
        int threads = 100;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            results.add(pool.submit(() -> {
                go.await();
                return limiter.tryConsume(key, 10, 0.001).allowed();
            }));
        }
        go.countDown();
        int allowed = 0;
        for (Future<Boolean> f : results) {
            if (f.get()) {
                allowed++;
            }
        }
        pool.shutdownNow();
        assertEquals(10, allowed, "a bucket of 10 must let exactly 10 of 100 simultaneous requests through");
    }
}
