package com.showseat.event;

import com.showseat.seat.SeatDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/events")
@Tag(name = "Events")
public class EventController {

    private final EventService service;

    public EventController(EventService service) {
        this.service = service;
    }

    @Operation(summary = "Upcoming events with live availability (public)")
    @GetMapping
    public List<EventDto> list() {
        return service.upcoming();
    }

    @Operation(summary = "One event (public)")
    @GetMapping("/{id}")
    public EventDto get(@PathVariable long id) {
        return service.get(id);
    }

    @Operation(summary = "Seat map of an event with each seat's current status (public)")
    @GetMapping("/{id}/seats")
    public List<SeatDto> seats(@PathVariable long id) {
        return service.seatMap(id);
    }

    @Operation(summary = "Create an event and generate its seats (ADMIN)")
    @SecurityRequirement(name = "bearerAuth")
    @PostMapping
    public ResponseEntity<EventDto> create(@Valid @RequestBody CreateEventRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(request));
    }

    @Operation(summary = "Edit event details (ADMIN)")
    @SecurityRequirement(name = "bearerAuth")
    @PutMapping("/{id}")
    public EventDto update(@PathVariable long id, @Valid @RequestBody UpdateEventRequest request) {
        return service.update(id, request);
    }

    @Operation(summary = "Delete an event that has no bookings (ADMIN)")
    @SecurityRequirement(name = "bearerAuth")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable long id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }
}
