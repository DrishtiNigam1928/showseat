package com.showseat.event;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "events")
public class Event {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 150)
    private String name;

    @Column(length = 1000)
    private String description;

    @Column(nullable = false, length = 150)
    private String venue;

    @Column(name = "starts_at", nullable = false)
    private Instant startsAt;

    @Column(name = "seat_rows", nullable = false)
    private int seatRows;

    @Column(name = "seats_per_row", nullable = false)
    private int seatsPerRow;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected Event() {
        // for JPA
    }

    public Event(String name, String description, String venue, Instant startsAt,
                 int seatRows, int seatsPerRow, Instant createdAt) {
        this.name = name;
        this.description = description;
        this.venue = venue;
        this.startsAt = startsAt;
        this.seatRows = seatRows;
        this.seatsPerRow = seatsPerRow;
        this.createdAt = createdAt;
    }

    public void update(String name, String description, String venue, Instant startsAt) {
        this.name = name;
        this.description = description;
        this.venue = venue;
        this.startsAt = startsAt;
    }

    public int totalSeats() {
        return seatRows * seatsPerRow;
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public String getDescription() { return description; }
    public String getVenue() { return venue; }
    public Instant getStartsAt() { return startsAt; }
    public int getSeatRows() { return seatRows; }
    public int getSeatsPerRow() { return seatsPerRow; }
    public Instant getCreatedAt() { return createdAt; }
}
