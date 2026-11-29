package com.showseat.auth;

import com.showseat.config.AppProperties;
import com.showseat.user.AppUser;
import com.showseat.user.Role;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class JwtService {

    private static final Logger log = LoggerFactory.getLogger(JwtService.class);

    private final SecretKey key;
    private final Duration lifetime;
    private final Clock clock;

    public JwtService(AppProperties props, Clock clock) {
        byte[] secret = props.jwt().secret().getBytes(StandardCharsets.UTF_8);
        if (secret.length < 32) {
            throw new IllegalStateException("app.jwt.secret must be at least 32 characters (set JWT_SECRET)");
        }
        String text = props.jwt().secret();
        boolean placeholder = text.contains("change-me") || text.contains("dev-only");
        if (placeholder && props.jwt().requireStrongSecret()) {
            throw new IllegalStateException(
                    "JWT_SECRET is still a placeholder. Generate one (e.g. `openssl rand -base64 48`) or unset REQUIRE_STRONG_SECRET for local demos.");
        }
        if (placeholder) {
            log.warn("Using a placeholder JWT secret. Fine for a local demo; anyone who knows it can forge tokens. "
                    + "Set JWT_SECRET and REQUIRE_STRONG_SECRET=true for any real deployment.");
        }
        this.key = Keys.hmacShaKeyFor(secret);
        this.lifetime = Duration.ofMinutes(props.jwt().expirationMinutes());
        this.clock = clock;
    }

    public String generate(AppUser user) {
        Instant now = clock.instant();
        return Jwts.builder()
                .id(UUID.randomUUID().toString()) // "jti": lets us revoke this one token on logout
                .subject(String.valueOf(user.getId()))
                .claim("email", user.getEmail())
                .claim("role", user.getRole().name())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(lifetime)))
                .signWith(key)
                .compact();
    }

    /** @throws JwtException if the token is malformed, tampered with or expired */
    public AuthUser parse(String token) {
        Claims claims = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
        return new AuthUser(
                Long.parseLong(claims.getSubject()),
                claims.get("email", String.class),
                Role.valueOf(claims.get("role", String.class)),
                claims.getId(),
                claims.getExpiration().toInstant());
    }
}
