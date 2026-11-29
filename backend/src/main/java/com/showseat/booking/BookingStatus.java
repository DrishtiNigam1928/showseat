package com.showseat.booking;

/**
 * Booking state machine.
 *
 * <pre>
 *   HELD ──pay──▶ PAID ──confirm──▶ CONFIRMED
 *     │
 *     └──timeout / release──▶ EXPIRED
 * </pre>
 *
 * CONFIRMED and EXPIRED are terminal. Every status change goes through {@link #canTransitionTo},
 * so an illegal jump (e.g. EXPIRED -> PAID) is rejected in one place.
 */
public enum BookingStatus {
    HELD,
    PAID,
    CONFIRMED,
    EXPIRED;

    public boolean canTransitionTo(BookingStatus next) {
        return switch (this) {
            case HELD -> next == PAID || next == EXPIRED;
            case PAID -> next == CONFIRMED;
            case CONFIRMED, EXPIRED -> false;
        };
    }

    /** Active bookings occupy their seat. Only EXPIRED frees it. */
    public boolean isActive() {
        return this != EXPIRED;
    }
}
