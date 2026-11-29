package com.showseat.booking;

import java.math.BigDecimal;
import java.time.Instant;

/** What the API returns for a booking. Also used as a JPQL constructor projection (see BookingRepository). */
public record BookingDto(Long id, Long eventId, String eventName, Long seatId, String seatLabel,
                         BookingStatus status, BigDecimal amount, Instant expiresAt,
                         String ticketCode, Instant createdAt) {
}
