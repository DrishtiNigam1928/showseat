package com.showseat.seat;

/** What every viewer of the seat map sees. AVAILABLE -> HELD -> SOLD, and HELD -> AVAILABLE when a hold ends. */
public enum SeatStatus {
    AVAILABLE,
    HELD,
    SOLD
}
