package com.showseat.seat;

import java.math.BigDecimal;

public record SeatDto(Long id, String label, String rowLabel, int seatNumber, BigDecimal price, SeatStatus status) {

    public static SeatDto from(Seat s) {
        return new SeatDto(s.getId(), s.getLabel(), s.getRowLabel(), s.getSeatNumber(), s.getPrice(), s.getStatus());
    }
}
