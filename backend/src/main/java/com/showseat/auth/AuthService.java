package com.showseat.auth;

import com.showseat.auth.AuthDtos.AuthResponse;
import com.showseat.auth.AuthDtos.LoginRequest;
import com.showseat.auth.AuthDtos.RegisterRequest;
import com.showseat.auth.AuthDtos.UserDto;
import com.showseat.common.ApiException;
import com.showseat.user.AppUser;
import com.showseat.user.Role;
import com.showseat.user.UserRepository;
import java.time.Clock;
import java.util.Locale;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AuthService {

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final JwtService jwt;
    private final Clock clock;
    private final TokenRevocationStore revocations;

    public AuthService(UserRepository users, PasswordEncoder encoder, JwtService jwt, Clock clock,
                       TokenRevocationStore revocations) {
        this.users = users;
        this.encoder = encoder;
        this.jwt = jwt;
        this.clock = clock;
        this.revocations = revocations;
    }

    /** Logs out: this exact token stops working immediately, even though it has not expired yet. */
    public void logout(AuthUser user) {
        if (user.tokenId() != null) {
            revocations.revoke(user.tokenId(), user.tokenExpiresAt());
        }
    }

    public AuthResponse register(RegisterRequest req) {
        String email = normalise(req.email());
        if (users.existsByEmail(email)) {
            throw ApiException.conflict("That email is already registered");
        }
        // Public sign-up can only ever create a normal USER. Admins are created by the seeder / SQL.
        AppUser user = users.save(new AppUser(req.name().trim(), email, encoder.encode(req.password()),
                Role.USER, clock.instant()));
        return new AuthResponse(jwt.generate(user), UserDto.from(user));
    }

    public AuthResponse login(LoginRequest req) {
        AppUser user = users.findByEmail(normalise(req.email()))
                .filter(u -> encoder.matches(req.password(), u.getPasswordHash()))
                .orElseThrow(() -> ApiException.unauthorized("Invalid email or password"));
        return new AuthResponse(jwt.generate(user), UserDto.from(user));
    }

    public UserDto me(long userId) {
        return users.findById(userId).map(UserDto::from)
                .orElseThrow(() -> ApiException.unauthorized("Account no longer exists"));
    }

    private static String normalise(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
