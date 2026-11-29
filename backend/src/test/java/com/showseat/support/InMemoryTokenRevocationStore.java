package com.showseat.support;

import com.showseat.auth.TokenRevocationStore;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Test stand-in for the Redis denylist, so auth tests need no Redis. */
public class InMemoryTokenRevocationStore implements TokenRevocationStore {

    private final Set<String> revoked = ConcurrentHashMap.newKeySet();

    @Override
    public void revoke(String tokenId, Instant expiresAt) {
        revoked.add(tokenId);
    }

    @Override
    public boolean isRevoked(String tokenId) {
        return revoked.contains(tokenId);
    }
}
