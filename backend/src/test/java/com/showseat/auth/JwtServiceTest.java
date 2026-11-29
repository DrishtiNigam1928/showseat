package com.showseat.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.showseat.config.AppProperties;
import com.showseat.support.MutableClock;
import com.showseat.user.AppUser;
import com.showseat.user.Role;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class JwtServiceTest {

    private static final String PLACEHOLDER = "dev-only-secret-change-me-dev-only-secret-change-me";
    private static final String STRONG = "k3Jx9vQ2mZpL7wTn4RbYc8HdUe5SfGa1";

    private static AppProperties props(String secret, boolean strict) {
        return new AppProperties(new AppProperties.Jwt(secret, 120, strict), null, null, null, null);
    }

    @Test
    void refusesToStartWithAPlaceholderSecretInStrictMode() {
        assertThrows(IllegalStateException.class, () -> new JwtService(props(PLACEHOLDER, true), new MutableClock()));
    }

    @Test
    void allowsAPlaceholderSecretForLocalDemosWhenNotStrict() {
        new JwtService(props(PLACEHOLDER, false), new MutableClock());
    }

    @Test
    void acceptsAStrongSecretInStrictMode() {
        new JwtService(props(STRONG, true), new MutableClock());
    }

    @Test
    void rejectsASecretShorterThan32Characters() {
        assertThrows(IllegalStateException.class, () -> new JwtService(props("too-short", false), new MutableClock()));
    }

    @Test
    void everyTokenGetsItsOwnIdAndCarriesItsExpiry() {
        JwtService jwt = new JwtService(props(STRONG, true), new MutableClock());
        AppUser user = new AppUser("Asha", "asha@test.dev", "hash", Role.USER, Instant.now());
        ReflectionTestUtils.setField(user, "id", 7L); // normally assigned by the database

        AuthUser a = jwt.parse(jwt.generate(user));
        AuthUser b = jwt.parse(jwt.generate(user));

        assertNotNull(a.tokenId());
        assertNotEquals(a.tokenId(), b.tokenId());
        assertEquals(Role.USER, a.role());
        assertNotNull(a.tokenExpiresAt());
    }
}
