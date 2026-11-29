package com.showseat.event;

import com.showseat.booking.BookingRepository;
import com.showseat.common.ApiException;
import com.showseat.seat.Seat;
import com.showseat.seat.SeatDto;
import com.showseat.seat.SeatRepository;
import com.showseat.seat.SeatStatus;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EventService {

    private final EventRepository events;
    private final SeatRepository seats;
    private final BookingRepository bookings;
    private final Clock clock;

    public EventService(EventRepository events, SeatRepository seats, BookingRepository bookings, Clock clock) {
        this.events = events;
        this.seats = seats;
        this.bookings = bookings;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<EventDto> upcoming() {
        Map<Long, Long> available = new HashMap<>();
        seats.availabilityByEvent().forEach(row -> available.put(row.getEventId(), row.getAvailable()));
        return events.findByStartsAtAfterOrderByStartsAtAsc(clock.instant()).stream()
                .map(e -> EventDto.from(e, available.getOrDefault(e.getId(), 0L)))
                .toList();
    }

    @Transactional(readOnly = true)
    public EventDto get(long id) {
        Event event = find(id);
        return EventDto.from(event, seats.countByEventIdAndStatus(id, SeatStatus.AVAILABLE));
    }

    @Transactional(readOnly = true)
    public List<SeatDto> seatMap(long eventId) {
        find(eventId);
        return seats.findByEventIdOrderByRowLabelAscSeatNumberAsc(eventId).stream().map(SeatDto::from).toList();
    }

    @Transactional
    public EventDto create(CreateEventRequest req) {
        int vipRows = req.vipRows() == null ? 0 : req.vipRows();
        if (vipRows > req.rows()) {
            throw ApiException.badRequest("vipRows cannot be more than rows");
        }
        if (vipRows > 0 && req.vipPrice() == null) {
            throw ApiException.badRequest("vipPrice is required when vipRows > 0");
        }

        Event event = events.save(new Event(req.name().trim(), blankToNull(req.description()), req.venue().trim(),
                req.startsAt(), req.rows(), req.seatsPerRow(), clock.instant()));

        List<Seat> grid = new ArrayList<>(req.rows() * req.seatsPerRow());
        for (int r = 0; r < req.rows(); r++) {
            String rowLabel = String.valueOf((char) ('A' + r));
            BigDecimal price = r < vipRows ? req.vipPrice() : req.price();
            for (int n = 1; n <= req.seatsPerRow(); n++) {
                grid.add(new Seat(event.getId(), rowLabel, n, price));
            }
        }
        seats.saveAll(grid);
        return EventDto.from(event, grid.size());
    }

    @Transactional
    public EventDto update(long id, UpdateEventRequest req) {
        Event event = find(id);
        event.update(req.name().trim(), blankToNull(req.description()), req.venue().trim(), req.startsAt());
        return EventDto.from(event, seats.countByEventIdAndStatus(id, SeatStatus.AVAILABLE));
    }

    @Transactional
    public void delete(long id) {
        find(id);
        if (bookings.existsByEventId(id)) {
            throw ApiException.conflict("This event already has bookings and cannot be deleted");
        }
        seats.deleteByEventId(id);
        events.deleteById(id);
    }

    private Event find(long id) {
        return events.findById(id).orElseThrow(() -> ApiException.notFound("Event not found"));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
