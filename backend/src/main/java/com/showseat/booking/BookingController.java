package com.showseat.booking;

import com.showseat.auth.AuthUser;
import com.showseat.ratelimit.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
@Tag(name = "Bookings")
@SecurityRequirement(name = "bearerAuth")
public class BookingController {

    private final BookingService bookingService;

    public BookingController(BookingService bookingService) {
        this.bookingService = bookingService;
    }

    @Operation(summary = "Hold a seat for 5 minutes (HELD). Rate limited per user with a Redis token bucket.")
    @PostMapping("/seats/{seatId}/hold")
    @RateLimit(name = "hold", capacity = 8, refillPerSecond = 1)
    public ResponseEntity<BookingDto> hold(@AuthenticationPrincipal AuthUser user, @PathVariable long seatId) {
        return ResponseEntity.status(HttpStatus.CREATED).body(bookingService.hold(user.id(), seatId));
    }

    @Operation(summary = "Pay for a held seat (mock payment). HELD -> PAID -> CONFIRMED")
    @PostMapping("/bookings/{bookingId}/pay")
    @RateLimit(name = "pay", capacity = 10, refillPerSecond = 0.5)
    public BookingDto pay(@AuthenticationPrincipal AuthUser user, @PathVariable long bookingId,
                          @Valid @RequestBody PayRequest request) {
        return bookingService.pay(user.id(), bookingId, request);
    }

    @Operation(summary = "Give up a held seat early (HELD -> EXPIRED)")
    @DeleteMapping("/bookings/{bookingId}")
    public ResponseEntity<Void> release(@AuthenticationPrincipal AuthUser user, @PathVariable long bookingId) {
        bookingService.release(user.id(), bookingId);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "My bookings, newest first")
    @GetMapping("/bookings/me")
    public List<BookingDto> mine(@AuthenticationPrincipal AuthUser user) {
        return bookingService.myBookings(user.id());
    }
}
