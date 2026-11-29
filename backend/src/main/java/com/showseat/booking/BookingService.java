package com.showseat.booking;

import com.showseat.common.ApiException;
import com.showseat.config.AppProperties;
import com.showseat.event.Event;
import com.showseat.event.EventRepository;
import com.showseat.metrics.AppMetrics;
import com.showseat.payment.MockPaymentGateway;
import com.showseat.payment.MockPaymentGateway.ChargeResult;
import com.showseat.payment.Payment;
import com.showseat.payment.PaymentMethod;
import com.showseat.payment.PaymentRepository;
import com.showseat.payment.PaymentStatus;
import com.showseat.realtime.SeatEventPublisher;
import com.showseat.seat.Seat;
import com.showseat.seat.SeatRepository;
import com.showseat.seat.SeatStatus;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The heart of the project. Three layers stop two people from getting the same seat:
 *
 * <ol>
 *   <li><b>Redis</b> {@code SET NX EX}: one atomic winner per seat, everyone else is rejected in
 *       microseconds without touching the database.</li>
 *   <li><b>Optimistic locking</b> ({@code @Version} on Seat): if two transactions read the same seat,
 *       the second UPDATE matches 0 rows and fails.</li>
 *   <li><b>UNIQUE active_seat_id</b> on bookings: the database refuses a second active booking for a
 *       seat no matter what the application did.</li>
 * </ol>
 *
 * Layers 2 and 3 work even if Redis is down, so Redis can only make things faster, never wrong.
 */
@Service
public class BookingService {

    private static final String CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SeatRepository seats;
    private final BookingRepository bookings;
    private final EventRepository events;
    private final PaymentRepository payments;
    private final SeatHoldStore holdStore;
    private final HoldExpiryService expiry;
    private final MockPaymentGateway gateway;
    private final SeatEventPublisher publisher;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final Duration holdDuration;
    private final int maxSeatsPerUser;
    private final AppMetrics metrics;

    public BookingService(SeatRepository seats, BookingRepository bookings, EventRepository events,
                          PaymentRepository payments, SeatHoldStore holdStore, HoldExpiryService expiry,
                          MockPaymentGateway gateway, SeatEventPublisher publisher, TransactionTemplate tx,
                          Clock clock, AppProperties props, AppMetrics metrics) {
        this.seats = seats;
        this.bookings = bookings;
        this.events = events;
        this.payments = payments;
        this.holdStore = holdStore;
        this.expiry = expiry;
        this.gateway = gateway;
        this.publisher = publisher;
        this.tx = tx;
        this.clock = clock;
        this.holdDuration = Duration.ofSeconds(props.booking().holdSeconds());
        this.maxSeatsPerUser = props.booking().maxSeatsPerUser();
        this.metrics = metrics;
    }

    private record HoldResult(Booking booking, Seat seat) {}

    private record PayResult(Booking booking, Seat seat, boolean confirmed) {}

    // ------------------------------------------------------------------ HOLD

    public BookingDto hold(long userId, long seatId) {
        Seat seat = seats.findById(seatId).orElseThrow(() -> ApiException.notFound("Seat not found"));
        Event event = events.findById(seat.getEventId())
                .orElseThrow(() -> ApiException.notFound("Event not found"));
        if (!event.getStartsAt().isAfter(clock.instant())) {
            throw ApiException.badRequest("This event has already started");
        }

        // A hold that already timed out should not block the next buyer while we wait for the cleanup job.
        expiry.expireStaleHold(seatId);

        long active = bookings.countByUserIdAndEventIdAndActiveSeatIdIsNotNull(userId, seat.getEventId());
        if (active >= maxSeatsPerUser) {
            throw ApiException.conflict("You can book at most " + maxSeatsPerUser + " seats for one event");
        }

        // Layer 1: Redis. Exactly one concurrent caller wins.
        if (!holdStore.tryAcquire(seatId, userId, holdDuration)) {
            metrics.holdLost();
            throw ApiException.conflict("Seat " + seat.getLabel() + " was just taken by someone else");
        }

        HoldResult result;
        try {
            result = tx.execute(status -> createHold(userId, seatId));
        } catch (ConcurrencyFailureException | DataIntegrityViolationException ex) {
            // Layers 2/3 rejected us: somebody else owns this seat. Give the Redis claim back.
            holdStore.release(seatId, userId);
            metrics.holdLost();
            throw ApiException.conflict("Seat " + seat.getLabel() + " was just taken by someone else");
        } catch (RuntimeException ex) {
            holdStore.release(seatId, userId);
            throw ex;
        }

        metrics.holdWon();
        publisher.seatChanged(result.seat());
        return view(result.booking().getId());
    }

    private HoldResult createHold(long userId, long seatId) {
        Seat seat = seats.findById(seatId).orElseThrow(() -> ApiException.notFound("Seat not found"));
        if (seat.getStatus() != SeatStatus.AVAILABLE) {
            throw ApiException.conflict("Seat " + seat.getLabel() + " is not available");
        }
        Instant now = clock.instant();
        seat.setStatus(SeatStatus.HELD);
        Booking booking = Booking.hold(userId, seat.getEventId(), seatId, seat.getPrice(), now, now.plus(holdDuration));
        // saveAndFlush sends the INSERT and the seat UPDATE now, so Layer 2 and 3 failures
        // surface inside this method instead of at some later commit.
        bookings.saveAndFlush(booking);
        seats.save(seat);
        seats.flush();
        return new HoldResult(booking, seat);
    }

    // ------------------------------------------------------------------- PAY

    public BookingDto pay(long userId, long bookingId, PayRequest request) {
        Booking booking = ownedBooking(userId, bookingId);
        if (booking.getStatus() != BookingStatus.HELD) {
            throw ApiException.conflict("Booking is " + booking.getStatus() + "; only HELD bookings can be paid");
        }
        if (!booking.getExpiresAt().isAfter(clock.instant())) {
            expiry.expireHold(bookingId, true);
            throw ApiException.gone("Your hold expired. Please pick the seat again.");
        }

        // Talk to the payment provider OUTSIDE any database transaction (never hold a DB
        // transaction open while waiting for an external service).
        ChargeResult charge = gateway.charge(booking.getAmount(), request.method(), request.simulateFailure());
        if (!charge.success()) {
            tx.executeWithoutResult(status -> payments.save(new Payment(
                    bookingId, booking.getAmount(), request.method(), PaymentStatus.FAILED,
                    charge.reference(), clock.instant())));
            throw new ApiException(HttpStatus.PAYMENT_REQUIRED, charge.message() + ". Your seat is still held, try again.");
        }

        PayResult result;
        try {
            result = tx.execute(status -> applyPayment(bookingId, booking.getAmount(), request.method(), charge));
        } catch (ConcurrencyFailureException | DataIntegrityViolationException ex) {
            throw ApiException.conflict("Your booking changed while paying (the hold may have expired). Please check My Tickets.");
        }

        if (!result.confirmed()) {
            throw ApiException.gone("Your hold expired while paying; the payment has been refunded.");
        }
        metrics.bookingConfirmed();
        holdStore.release(result.booking().getSeatId(), userId); // seat is SOLD now, drop the temporary claim
        publisher.seatChanged(result.seat());
        return view(bookingId);
    }

    private PayResult applyPayment(long bookingId, BigDecimal amount, PaymentMethod method, ChargeResult charge) {
        Booking booking = bookings.findById(bookingId).orElseThrow(() -> ApiException.notFound("Booking not found"));
        Seat seat = seats.findById(booking.getSeatId()).orElseThrow(() -> ApiException.notFound("Seat not found"));
        Instant now = clock.instant();

        // Re-check inside the transaction: the hold may have ended while we were talking to the gateway.
        if (booking.getStatus() != BookingStatus.HELD || !booking.getExpiresAt().isAfter(now)) {
            payments.save(new Payment(bookingId, amount, method, PaymentStatus.REFUNDED, charge.reference(), now));
            return new PayResult(booking, seat, false);
        }

        booking.transitionTo(BookingStatus.PAID, now);
        payments.save(new Payment(bookingId, amount, method, PaymentStatus.SUCCESS, charge.reference(), now));

        // A real system might confirm asynchronously from a provider webhook; here it is immediate.
        booking.transitionTo(BookingStatus.CONFIRMED, now);
        booking.setTicketCode(newTicketCode());
        seat.setStatus(SeatStatus.SOLD);

        bookings.saveAndFlush(booking);
        seats.saveAndFlush(seat);
        return new PayResult(booking, seat, true);
    }

    // --------------------------------------------------------------- RELEASE

    public void release(long userId, long bookingId) {
        Booking booking = ownedBooking(userId, bookingId);
        if (booking.getStatus() != BookingStatus.HELD) {
            throw ApiException.conflict("Only a HELD booking can be released (this one is " + booking.getStatus() + ")");
        }
        if (!expiry.expireHold(bookingId, false)) {
            throw ApiException.conflict("This booking can no longer be released");
        }
    }

    // ----------------------------------------------------------------- QUERY

    public List<BookingDto> myBookings(long userId) {
        return bookings.findViewsByUserId(userId, PageRequest.of(0, 100));
    }

    private Booking ownedBooking(long userId, long bookingId) {
        Booking booking = bookings.findById(bookingId).orElseThrow(() -> ApiException.notFound("Booking not found"));
        if (!booking.getUserId().equals(userId)) {
            throw ApiException.notFound("Booking not found"); // do not reveal other people's booking ids
        }
        return booking;
    }

    private BookingDto view(long bookingId) {
        return bookings.findViewById(bookingId).orElseThrow(() -> ApiException.notFound("Booking not found"));
    }

    private static String newTicketCode() {
        StringBuilder sb = new StringBuilder("SS-");
        for (int i = 0; i < 8; i++) {
            sb.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
        }
        return sb.toString();
    }
}
