package com.showseat.ratelimit;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Put on a controller method to protect it with a token bucket.
 *
 * <pre>
 * &#064;RateLimit(name = "hold", capacity = 8, refillPerSecond = 1)
 * </pre>
 *
 * means: a client may burst 8 requests, after that one request per second.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RateLimit {

    /** Separate buckets per endpoint group, e.g. "hold" or "login". */
    String name();

    /** Bucket size = the largest burst allowed. */
    int capacity();

    /** Tokens added back per second = the sustained rate. */
    double refillPerSecond();

    /** Who is being limited: the logged-in user or the client IP. */
    KeyBy by() default KeyBy.USER;

    enum KeyBy {
        USER,
        IP
    }
}
