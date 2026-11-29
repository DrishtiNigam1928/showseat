package com.showseat.booking;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.showseat.common.ApiException;
import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class BookingStatusTest {

    @Test
    void allowsOnlyTheDocumentedTransitions() {
        assertTrue(BookingStatus.HELD.canTransitionTo(BookingStatus.PAID));
        assertTrue(BookingStatus.HELD.canTransitionTo(BookingStatus.EXPIRED));
        assertTrue(BookingStatus.PAID.canTransitionTo(BookingStatus.CONFIRMED));

        assertFalse(BookingStatus.HELD.canTransitionTo(BookingStatus.CONFIRMED)); // cannot skip PAID
        assertFalse(BookingStatus.PAID.canTransitionTo(BookingStatus.EXPIRED));
        assertFalse(BookingStatus.PAID.canTransitionTo(BookingStatus.HELD));
        assertFalse(BookingStatus.EXPIRED.canTransitionTo(BookingStatus.PAID));    // terminal
        assertFalse(BookingStatus.EXPIRED.canTransitionTo(BookingStatus.HELD));
        assertFalse(BookingStatus.CONFIRMED.canTransitionTo(BookingStatus.EXPIRED)); // terminal
    }

    @Test
    void expiringABookingFreesItsSeatForTheUniqueIndex() {
        Instant now = Instant.now();
        Booking booking = Booking.hold(1L, 2L, 3L, BigDecimal.TEN, now, now.plusSeconds(300));
        assertEquals(3L, booking.getActiveSeatId());

        booking.transitionTo(BookingStatus.EXPIRED, now);

        assertEquals(BookingStatus.EXPIRED, booking.getStatus());
        assertNull(booking.getActiveSeatId());
    }

    @Test
    void confirmedBookingKeepsTheSeatLocked() {
        Instant now = Instant.now();
        Booking booking = Booking.hold(1L, 2L, 3L, BigDecimal.TEN, now, now.plusSeconds(300));
        booking.transitionTo(BookingStatus.PAID, now);
        booking.transitionTo(BookingStatus.CONFIRMED, now);
        assertEquals(3L, booking.getActiveSeatId());
    }

    @Test
    void illegalTransitionIsRejectedWithConflict() {
        Instant now = Instant.now();
        Booking booking = Booking.hold(1L, 2L, 3L, BigDecimal.TEN, now, now.plusSeconds(300));
        booking.transitionTo(BookingStatus.EXPIRED, now);

        ApiException ex = assertThrows(ApiException.class, () -> booking.transitionTo(BookingStatus.PAID, now));
        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
    }
}
