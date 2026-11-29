package com.showseat.realtime;

import com.showseat.seat.SeatStatus;

/** Message pushed to every browser watching an event's seat map. */
public record SeatUpdate(long eventId, long seatId, String label, SeatStatus status) {
}
