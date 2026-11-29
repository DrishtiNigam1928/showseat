package com.showseat.ratelimit;

import com.showseat.auth.AuthUser;
import com.showseat.common.RateLimitExceededException;
import com.showseat.config.AppProperties;
import com.showseat.metrics.AppMetrics;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/** Reads {@link RateLimit} from the controller method and enforces it before the method runs. */
@Component
public class RateLimitInterceptor implements HandlerInterceptor {

    private final RateLimiter limiter;
    private final boolean trustForwardedHeader;
    private final AppMetrics metrics;

    public RateLimitInterceptor(RateLimiter limiter, AppProperties props, AppMetrics metrics) {
        this.limiter = limiter;
        this.metrics = metrics;
        this.trustForwardedHeader = props.rateLimit() != null && props.rateLimit().trustForwardedHeader();
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod method)) {
            return true;
        }
        RateLimit rule = method.getMethodAnnotation(RateLimit.class);
        if (rule == null) {
            return true;
        }

        String who = identify(rule, request);
        String key = "rl:" + rule.name() + ":" + who;
        RateLimitResult result = limiter.tryConsume(key, rule.capacity(), rule.refillPerSecond());

        response.setHeader("X-RateLimit-Limit", String.valueOf(rule.capacity()));
        response.setHeader("X-RateLimit-Remaining", String.valueOf(result.remaining()));

        if (!result.allowed()) {
            metrics.rateLimited(rule.name());
            long retryAfterSeconds = Math.max(1, (long) Math.ceil(result.retryAfterMillis() / 1000.0));
            throw new RateLimitExceededException(retryAfterSeconds);
        }
        return true;
    }

    private String identify(RateLimit rule, HttpServletRequest request) {
        if (rule.by() == RateLimit.KeyBy.USER) {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.getPrincipal() instanceof AuthUser user) {
                return "user:" + user.id();
            }
        }
        return "ip:" + ClientIp.resolve(request, trustForwardedHeader);
    }
}
