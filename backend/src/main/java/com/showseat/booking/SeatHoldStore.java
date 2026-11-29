package com.showseat.booking;

import java.time.Duration;

/**
 * Short-lived, fast "someone is holding this seat" lock.
 * It is an optimisation and a first filter, NOT the source of truth: the database still enforces
 * correctness (seat @Version + UNIQUE active_seat_id), so losing Redis can never cause a double booking.
 */
public interface SeatHoldStore {

    /** Atomically claim the seat. Exactly one concurrent caller gets {@code true}. */
    boolean tryAcquire(long seatId, long userId, Duration ttl);

    /** Release the claim, but only if {@code userId} still owns it. */
    void release(long seatId, long userId);
}
