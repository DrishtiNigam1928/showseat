package com.showseat.booking;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.showseat.common.ApiException;
import com.showseat.event.CreateEventRequest;
import com.showseat.event.EventDto;
import com.showseat.event.EventService;
import com.showseat.payment.PaymentMethod;
import com.showseat.payment.PaymentRepository;
import com.showseat.seat.Seat;
import com.showseat.seat.SeatRepository;
import com.showseat.seat.SeatStatus;
import com.showseat.support.MutableClock;
import com.showseat.support.SwitchableSeatHoldStore;
import com.showseat.support.TestInfra;
import com.showseat.user.AppUser;
import com.showseat.user.Role;
import com.showseat.user.UserRepository;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;

/**
 * End-to-end tests of the booking engine against a real (in-memory H2) database and the real Flyway
 * schema, including the UNIQUE index and @Version columns. Redis is replaced by an in-memory fake.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestInfra.class)
class BookingFlowTest {

    @Autowired BookingService bookingService;
    @Autowired HoldExpiryService expiryService;
    @Autowired EventService eventService;
    @Autowired BookingRepository bookings;
    @Autowired SeatRepository seats;
    @Autowired PaymentRepository payments;
    @Autowired UserRepository users;
    @Autowired MutableClock clock;
    @Autowired SwitchableSeatHoldStore holdStore;

    private EventDto event;
    private List<Seat> seatList;

    @BeforeEach
    void freshData() {
        payments.deleteAllInBatch();
        bookings.deleteAllInBatch();
        seats.deleteAllInBatch();
        users.deleteAllInBatch();
        // events are only referenced by seats/bookings, which are gone now
        eventService.upcoming().forEach(e -> eventService.delete(e.id()));
        clock.reset();
        holdStore.reset();

        event = eventService.create(new CreateEventRequest("Test Gig", null, "Test Hall",
                Instant.now().plus(Duration.ofDays(30)), 3, 4, new BigDecimal("500.00"), 0, null));
        seatList = seats.findByEventIdOrderByRowLabelAscSeatNumberAsc(event.id());
    }

    // ------------------------------------------------------------ the hard part

    @Test
    void ofFiftyUsersClickingTheSameSeatExactlyOneWins() throws Exception {
        long seatId = seatList.get(0).getId();
        List<Long> userIds = createUsers(50);

        Outcome outcome = raceForSeat(userIds, seatId);

        assertEquals(1, outcome.winners, "exactly one user may get the seat");
        assertEquals(49, outcome.conflicts, "everyone else must get a clean 409");
        assertEquals(0, outcome.unexpected, "no 500s or other surprises");
        assertEquals(1, activeBookingsForSeat(seatId));
        assertEquals(SeatStatus.HELD, seats.findById(seatId).orElseThrow().getStatus());
    }

    @Test
    void databaseAloneStopsDoubleBookingWhenRedisIsDown() throws Exception {
        holdStore.redisDown = true; // every request is waved through the Redis layer
        long seatId = seatList.get(1).getId();
        List<Long> userIds = createUsers(50);

        Outcome outcome = raceForSeat(userIds, seatId);

        assertEquals(1, outcome.winners, "@Version + UNIQUE(active_seat_id) must still allow only one winner");
        assertEquals(49, outcome.conflicts);
        assertEquals(0, outcome.unexpected);
        assertEquals(1, activeBookingsForSeat(seatId));
    }

    // ---------------------------------------------------------- state machine

    @Test
    void happyPathHeldToConfirmedMarksTheSeatSold() {
        long user = createUsers(1).get(0);
        long seatId = seatList.get(2).getId();

        BookingDto held = bookingService.hold(user, seatId);
        assertEquals(BookingStatus.HELD, held.status());

        BookingDto confirmed = bookingService.pay(user, held.id(), new PayRequest(PaymentMethod.UPI, false));

        assertEquals(BookingStatus.CONFIRMED, confirmed.status());
        assertNotNull(confirmed.ticketCode());
        assertTrue(confirmed.ticketCode().startsWith("SS-"));
        assertEquals(SeatStatus.SOLD, seats.findById(seatId).orElseThrow().getStatus());
        assertEquals(1, payments.findByBookingId(held.id()).size());
    }

    @Test
    void holdThatRunsOutReturnsTheSeatToThePool() {
        List<Long> users = createUsers(2);
        long seatId = seatList.get(3).getId();
        BookingDto held = bookingService.hold(users.get(0), seatId);

        clock.advance(Duration.ofSeconds(301)); // past the 5 minute hold
        int released = expiryService.releaseExpiredHolds();

        assertEquals(1, released);
        assertEquals(BookingStatus.EXPIRED, bookings.findById(held.id()).orElseThrow().getStatus());
        assertEquals(SeatStatus.AVAILABLE, seats.findById(seatId).orElseThrow().getStatus());

        // and somebody else can now take it
        BookingDto second = bookingService.hold(users.get(1), seatId);
        assertEquals(BookingStatus.HELD, second.status());
    }

    @Test
    void staleHoldIsFreedLazilyEvenBeforeTheCleanupJobRuns() {
        List<Long> users = createUsers(2);
        long seatId = seatList.get(4).getId();
        bookingService.hold(users.get(0), seatId);

        clock.advance(Duration.ofSeconds(301)); // no cleanup call on purpose
        BookingDto second = bookingService.hold(users.get(1), seatId);

        assertEquals(BookingStatus.HELD, second.status());
    }

    @Test
    void payingAfterTheHoldExpiredIsRejectedWith410() {
        long user = createUsers(1).get(0);
        long seatId = seatList.get(5).getId();
        BookingDto held = bookingService.hold(user, seatId);

        clock.advance(Duration.ofSeconds(301));
        ApiException ex = assertThrows(ApiException.class,
                () -> bookingService.pay(user, held.id(), new PayRequest(PaymentMethod.CARD, false)));

        assertEquals(HttpStatus.GONE, ex.getStatus());
        assertEquals(SeatStatus.AVAILABLE, seats.findById(seatId).orElseThrow().getStatus());
    }

    @Test
    void declinedPaymentKeepsTheSeatHeldSoTheUserCanRetry() {
        long user = createUsers(1).get(0);
        BookingDto held = bookingService.hold(user, seatList.get(6).getId());

        ApiException ex = assertThrows(ApiException.class,
                () -> bookingService.pay(user, held.id(), new PayRequest(PaymentMethod.CARD, true)));
        assertEquals(HttpStatus.PAYMENT_REQUIRED, ex.getStatus());
        assertEquals(BookingStatus.HELD, bookings.findById(held.id()).orElseThrow().getStatus());

        BookingDto confirmed = bookingService.pay(user, held.id(), new PayRequest(PaymentMethod.CARD, false));
        assertEquals(BookingStatus.CONFIRMED, confirmed.status());
        assertEquals(2, payments.findByBookingId(held.id()).size()); // one FAILED, one SUCCESS
    }

    @Test
    void releasingAHoldEarlyFreesTheSeat() {
        long user = createUsers(1).get(0);
        long seatId = seatList.get(7).getId();
        BookingDto held = bookingService.hold(user, seatId);

        bookingService.release(user, held.id());

        assertEquals(BookingStatus.EXPIRED, bookings.findById(held.id()).orElseThrow().getStatus());
        assertEquals(SeatStatus.AVAILABLE, seats.findById(seatId).orElseThrow().getStatus());
    }

    @Test
    void oneUserCannotHoardMoreThanTheLimitPerEvent() {
        long user = createUsers(1).get(0);
        for (int i = 0; i < 4; i++) {
            bookingService.hold(user, seatList.get(i).getId());
        }

        ApiException ex = assertThrows(ApiException.class,
                () -> bookingService.hold(user, seatList.get(4).getId()));

        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
    }

    // ----------------------------------------------------------------- helpers

    private record Outcome(int winners, int conflicts, int unexpected) {}

    private Outcome raceForSeat(List<Long> userIds, long seatId) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(userIds.size());
        CountDownLatch ready = new CountDownLatch(userIds.size());
        CountDownLatch go = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();
        for (Long userId : userIds) {
            Callable<String> click = () -> {
                ready.countDown();
                go.await();
                try {
                    bookingService.hold(userId, seatId);
                    return "WIN";
                } catch (ApiException e) {
                    return e.getStatus() == HttpStatus.CONFLICT ? "CONFLICT" : "OTHER:" + e.getStatus();
                } catch (Exception e) {
                    return "OTHER:" + e;
                }
            };
            futures.add(pool.submit(click));
        }
        ready.await();
        go.countDown(); // everybody clicks at the same instant
        int win = 0;
        int conflict = 0;
        int other = 0;
        for (Future<String> f : futures) {
            String r = f.get(60, TimeUnit.SECONDS);
            if (r.equals("WIN")) {
                win++;
            } else if (r.equals("CONFLICT")) {
                conflict++;
            } else {
                other++;
                System.err.println("Unexpected outcome: " + r);
            }
        }
        pool.shutdownNow();
        return new Outcome(win, conflict, other);
    }

    private long activeBookingsForSeat(long seatId) {
        return bookings.findAll().stream()
                .filter(b -> b.getSeatId().equals(seatId) && b.getActiveSeatId() != null)
                .count();
    }

    private List<Long> createUsers(int n) {
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            AppUser u = users.save(new AppUser("User " + i, "user" + i + "-" + System.nanoTime() + "@test.dev",
                    "x", Role.USER, Instant.now()));
            ids.add(u.getId());
        }
        return ids;
    }
}
