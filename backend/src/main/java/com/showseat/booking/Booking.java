package com.showseat.booking;

import com.showseat.common.ApiException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "bookings")
public class Booking {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "event_id", nullable = false)
    private Long eventId;

    @Column(name = "seat_id", nullable = false)
    private Long seatId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private BookingStatus status;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal amount;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "ticket_code", length = 30)
    private String ticketCode;

    /**
     * Equals seatId while the booking is active, NULL once it is EXPIRED. The UNIQUE index on this
     * column is the last line of defence against double booking: the database itself refuses a
     * second active booking for the same seat, even if Redis and the application logic both fail.
     */
    @Column(name = "active_seat_id")
    private Long activeSeatId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected Booking() {
        // for JPA
    }

    public static Booking hold(Long userId, Long eventId, Long seatId, BigDecimal amount, Instant now, Instant expiresAt) {
        Booking b = new Booking();
        b.userId = userId;
        b.eventId = eventId;
        b.seatId = seatId;
        b.status = BookingStatus.HELD;
        b.amount = amount;
        b.expiresAt = expiresAt;
        b.activeSeatId = seatId;
        b.createdAt = now;
        b.updatedAt = now;
        return b;
    }

    /** The only way to change {@link #status}; enforces the state machine. */
    public void transitionTo(BookingStatus next, Instant now) {
        if (!status.canTransitionTo(next)) {
            throw ApiException.conflict("Illegal booking transition " + status + " -> " + next);
        }
        this.status = next;
        this.updatedAt = now;
        if (!next.isActive()) {
            this.activeSeatId = null; // frees the seat for the UNIQUE index
        }
    }

    public void setTicketCode(String ticketCode) { this.ticketCode = ticketCode; }

    public Long getId() { return id; }
    public Long getUserId() { return userId; }
    public Long getEventId() { return eventId; }
    public Long getSeatId() { return seatId; }
    public BookingStatus getStatus() { return status; }
    public BigDecimal getAmount() { return amount; }
    public Instant getExpiresAt() { return expiresAt; }
    public String getTicketCode() { return ticketCode; }
    public Long getActiveSeatId() { return activeSeatId; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Long getVersion() { return version; }
}
