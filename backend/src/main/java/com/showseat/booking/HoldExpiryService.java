package com.showseat.booking;

import com.showseat.metrics.AppMetrics;
import com.showseat.realtime.SeatEventPublisher;
import com.showseat.seat.Seat;
import com.showseat.seat.SeatRepository;
import com.showseat.seat.SeatStatus;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Ends holds (HELD -> EXPIRED) and gives the seat back (HELD -> AVAILABLE).
 * Used by the scheduled cleanup, by "release my hold", and lazily when someone clicks a seat whose
 * hold has already run out but the cleanup job has not visited yet.
 */
@Service
public class HoldExpiryService {

    private static final Logger log = LoggerFactory.getLogger(HoldExpiryService.class);
    private static final int BATCH_SIZE = 200;

    private final BookingRepository bookings;
    private final SeatRepository seats;
    private final SeatHoldStore holdStore;
    private final SeatEventPublisher publisher;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final AppMetrics metrics;

    public HoldExpiryService(BookingRepository bookings, SeatRepository seats, SeatHoldStore holdStore,
                             SeatEventPublisher publisher, TransactionTemplate tx, Clock clock,
                             AppMetrics metrics) {
        this.bookings = bookings;
        this.seats = seats;
        this.holdStore = holdStore;
        this.publisher = publisher;
        this.tx = tx;
        this.clock = clock;
        this.metrics = metrics;
    }

    private record Released(Booking booking, Seat seat) {}

    /** Releases every hold whose deadline has passed. Returns how many were released. */
    public int releaseExpiredHolds() {
        List<Booking> due = bookings.findByStatusAndExpiresAtBefore(
                BookingStatus.HELD, clock.instant(), PageRequest.of(0, BATCH_SIZE));
        int released = 0;
        for (Booking b : due) {
            if (expireHold(b.getId(), true)) {
                released++;
            }
        }
        if (released > 0) {
            metrics.holdsExpired(released);
            log.info("Released {} expired seat hold(s)", released);
        }
        return released;
    }

    /** If the seat's current hold already ran out, free it right now instead of waiting for the job. */
    public void expireStaleHold(long seatId) {
        Instant now = clock.instant();
        bookings.findByActiveSeatId(seatId)
                .filter(b -> b.getStatus() == BookingStatus.HELD && !b.getExpiresAt().isAfter(now))
                .ifPresent(b -> expireHold(b.getId(), true));
    }

    /**
     * @param requirePastDeadline true for the timer (only expire if time is up), false when the user
     *                            chooses to release their own hold early
     * @return true if this call ended the hold, false if it was already ended/paid or another
     *         instance got there first
     */
    public boolean expireHold(long bookingId, boolean requirePastDeadline) {
        Released released;
        try {
            released = tx.execute(status -> {
                Booking booking = bookings.findById(bookingId).orElse(null);
                if (booking == null || booking.getStatus() != BookingStatus.HELD) {
                    return null;
                }
                Instant now = clock.instant();
                if (requirePastDeadline && booking.getExpiresAt().isAfter(now)) {
                    return null;
                }
                Seat seat = seats.findById(booking.getSeatId()).orElseThrow();
                booking.transitionTo(BookingStatus.EXPIRED, now);
                if (seat.getStatus() == SeatStatus.HELD) {
                    seat.setStatus(SeatStatus.AVAILABLE);
                }
                bookings.saveAndFlush(booking); // flushes the seat too; version checks happen here
                return new Released(booking, seat);
            });
        } catch (ConcurrencyFailureException ex) {
            // The user paid at the same instant, or another instance already expired it.
            // Optimistic locking told us we lost the race, which is fine: skip.
            return false;
        }
        if (released == null) {
            return false;
        }
        holdStore.release(released.booking().getSeatId(), released.booking().getUserId());
        publisher.seatChanged(released.seat()); // after commit
        return true;
    }
}
