package com.showseat.auth;

import java.time.Instant;

/** Remembers tokens that were logged out before they expired. */
public interface TokenRevocationStore {

    /** Blocks the token until {@code expiresAt}; after that it is invalid anyway, so the entry can vanish. */
    void revoke(String tokenId, Instant expiresAt);

    boolean isRevoked(String tokenId);
}
