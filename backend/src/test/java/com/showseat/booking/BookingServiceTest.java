package com.showseat.booking;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.showseat.common.ApiException;
import com.showseat.config.AppProperties;
import com.showseat.event.Event;
import com.showseat.metrics.AppMetrics;
import com.showseat.event.EventRepository;
import com.showseat.payment.MockPaymentGateway;
import com.showseat.payment.Payment;
import com.showseat.payment.PaymentMethod;
import com.showseat.payment.PaymentRepository;
import com.showseat.payment.PaymentStatus;
import com.showseat.realtime.SeatEventPublisher;
import com.showseat.seat.Seat;
import com.showseat.seat.SeatRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Pure unit tests: every collaborator is a mock, so these run in milliseconds with no database or Redis. */
class BookingServiceTest {

    private static final long USER = 7L;
    private static final long SEAT_ID = 100L;
    private static final long EVENT_ID = 5L;

    private final Instant now = Instant.parse("2026-11-01T10:00:00Z");
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);

    private SeatRepository seats;
    private BookingRepository bookings;
    private EventRepository events;
    private PaymentRepository payments;
    private SeatHoldStore holdStore;
    private HoldExpiryService expiry;
    private SeatEventPublisher publisher;
    private BookingService service;
    private SimpleMeterRegistry registry;

    private Seat seat;

    @BeforeEach
    void setUp() {
        seats = mock(SeatRepository.class);
        bookings = mock(BookingRepository.class);
        events = mock(EventRepository.class);
        payments = mock(PaymentRepository.class);
        holdStore = mock(SeatHoldStore.class);
        expiry = mock(HoldExpiryService.class);
        publisher = mock(SeatEventPublisher.class);

        // A TransactionTemplate over a mock manager simply runs the callback, which is all we need here.
        TransactionTemplate tx = new TransactionTemplate(mock(PlatformTransactionManager.class));
        AppProperties props = new AppProperties(null, new AppProperties.Booking(300, 4, false, 10_000), null, null, null);
        registry = new SimpleMeterRegistry();
        service = new BookingService(seats, bookings, events, payments, holdStore, expiry,
                new MockPaymentGateway(), publisher, tx, clock, props, new AppMetrics(registry));

        seat = new Seat(EVENT_ID, "A", 1, new BigDecimal("500.00"));
        when(seats.findById(SEAT_ID)).thenReturn(Optional.of(seat));
        when(events.findById(EVENT_ID)).thenReturn(Optional.of(eventStartingAt(now.plus(Duration.ofDays(3)))));
    }

    @Test
    void hold_isRejectedBeforeTheDatabaseWhenSomeoneElseWonTheRedisClaim() {
        when(bookings.countByUserIdAndEventIdAndActiveSeatIdIsNotNull(anyLong(), anyLong())).thenReturn(0L);
        when(holdStore.tryAcquire(anyLong(), anyLong(), any())).thenReturn(false);

        ApiException ex = assertThrows(ApiException.class, () -> service.hold(USER, SEAT_ID));

        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
        verify(bookings, never()).saveAndFlush(any());
        verify(publisher, never()).seatChanged(any());
        assertEquals(1.0, registry.counter("showseat.holds", "result", "lost").count());
        assertEquals(0.0, registry.counter("showseat.holds", "result", "won").count());
    }

    @Test
    void hold_givesTheRedisClaimBackWhenTheDatabaseRejectsTheBooking() {
        when(bookings.countByUserIdAndEventIdAndActiveSeatIdIsNotNull(anyLong(), anyLong())).thenReturn(0L);
        when(holdStore.tryAcquire(anyLong(), anyLong(), any())).thenReturn(true);
        // The UNIQUE(active_seat_id) index fires, as it would if another transaction got there first.
        when(bookings.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate key"));

        ApiException ex = assertThrows(ApiException.class, () -> service.hold(USER, SEAT_ID));

        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
        verify(holdStore).release(SEAT_ID, USER); // otherwise the seat would stay locked for 5 minutes
        verify(publisher, never()).seatChanged(any());
    }

    @Test
    void hold_enforcesTheSeatsPerUserLimit() {
        when(bookings.countByUserIdAndEventIdAndActiveSeatIdIsNotNull(USER, EVENT_ID)).thenReturn(4L);

        ApiException ex = assertThrows(ApiException.class, () -> service.hold(USER, SEAT_ID));

        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
        verify(holdStore, never()).tryAcquire(anyLong(), anyLong(), any());
    }

    @Test
    void hold_isRefusedOnceTheEventHasStarted() {
        when(events.findById(EVENT_ID)).thenReturn(Optional.of(eventStartingAt(now.minusSeconds(60))));

        ApiException ex = assertThrows(ApiException.class, () -> service.hold(USER, SEAT_ID));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
        verify(holdStore, never()).tryAcquire(anyLong(), anyLong(), any());
    }

    @Test
    void pay_declinedPaymentIsRecordedAndTheSeatStaysHeld() {
        Booking held = Booking.hold(USER, EVENT_ID, SEAT_ID, seat.getPrice(), now, now.plusSeconds(300));
        when(bookings.findById(1L)).thenReturn(Optional.of(held));

        ApiException ex = assertThrows(ApiException.class,
                () -> service.pay(USER, 1L, new PayRequest(PaymentMethod.CARD, true)));

        assertEquals(HttpStatus.PAYMENT_REQUIRED, ex.getStatus());
        ArgumentCaptor<Payment> saved = ArgumentCaptor.forClass(Payment.class);
        verify(payments).save(saved.capture());
        assertEquals(PaymentStatus.FAILED, saved.getValue().getStatus());
        assertEquals(BookingStatus.HELD, held.getStatus()); // still payable, the hold is untouched
        verify(publisher, never()).seatChanged(any());
    }

    @Test
    void pay_onSomeoneElsesBookingLooksLikeNotFound() {
        Booking others = Booking.hold(999L, EVENT_ID, SEAT_ID, seat.getPrice(), now, now.plusSeconds(300));
        when(bookings.findById(1L)).thenReturn(Optional.of(others));

        ApiException ex = assertThrows(ApiException.class,
                () -> service.pay(USER, 1L, new PayRequest(PaymentMethod.UPI, false)));

        assertEquals(HttpStatus.NOT_FOUND, ex.getStatus());
    }

    @Test
    void myBookings_delegatesToTheRepository() {
        when(bookings.findViewsByUserId(anyLong(), any())).thenReturn(List.of());
        assertEquals(0, service.myBookings(USER).size());
    }

    private Event eventStartingAt(Instant startsAt) {
        return new Event("Test Event", null, "Test Venue", startsAt, 2, 2, now);
    }
}
