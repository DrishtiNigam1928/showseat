package com.showseat.auth;

import com.showseat.user.Role;
import java.time.Instant;

/**
 * The authenticated caller, rebuilt from the JWT on every request (no session, no DB hit).
 * {@code tokenId} and {@code tokenExpiresAt} identify the exact token, so logout can revoke just that one.
 */
public record AuthUser(long id, String email, Role role, String tokenId, Instant tokenExpiresAt) {
}
