package com.showseat.event;

import java.time.Instant;

public record EventDto(Long id, String name, String description, String venue, Instant startsAt,
                       int rows, int seatsPerRow, int totalSeats, long availableSeats) {

    public static EventDto from(Event e, long availableSeats) {
        return new EventDto(e.getId(), e.getName(), e.getDescription(), e.getVenue(), e.getStartsAt(),
                e.getSeatRows(), e.getSeatsPerRow(), e.totalSeats(), availableSeats);
    }
}
