package com.showseat.seat;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SeatRepository extends JpaRepository<Seat, Long> {

    List<Seat> findByEventIdOrderByRowLabelAscSeatNumberAsc(Long eventId);

    long countByEventIdAndStatus(Long eventId, SeatStatus status);

    @Query("select s.eventId as eventId, count(s) as available from Seat s "
            + "where s.status = com.showseat.seat.SeatStatus.AVAILABLE group by s.eventId")
    List<AvailabilityRow> availabilityByEvent();

    @Modifying
    @Query("delete from Seat s where s.eventId = :eventId")
    void deleteByEventId(@Param("eventId") Long eventId);

    interface AvailabilityRow {
        Long getEventId();

        Long getAvailable();
    }
}
