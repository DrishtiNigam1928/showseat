package com.showseat.booking;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface BookingRepository extends JpaRepository<Booking, Long> {

    Optional<Booking> findByActiveSeatId(Long seatId);

    long countByUserIdAndEventIdAndActiveSeatIdIsNotNull(Long userId, Long eventId);

    List<Booking> findByStatusAndExpiresAtBefore(BookingStatus status, Instant cutoff, Pageable pageable);

    boolean existsByEventId(Long eventId);

    @Query("select new com.showseat.booking.BookingDto(b.id, b.eventId, e.name, b.seatId, s.label, b.status, "
            + "b.amount, b.expiresAt, b.ticketCode, b.createdAt) "
            + "from Booking b, Event e, Seat s "
            + "where e.id = b.eventId and s.id = b.seatId and b.userId = :userId "
            + "order by b.createdAt desc, b.id desc")
    List<BookingDto> findViewsByUserId(@Param("userId") Long userId, Pageable pageable);

    @Query("select new com.showseat.booking.BookingDto(b.id, b.eventId, e.name, b.seatId, s.label, b.status, "
            + "b.amount, b.expiresAt, b.ticketCode, b.createdAt) "
            + "from Booking b, Event e, Seat s "
            + "where e.id = b.eventId and s.id = b.seatId and b.id = :id")
    Optional<BookingDto> findViewById(@Param("id") Long id);
}
