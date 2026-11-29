package com.showseat.realtime;

import com.showseat.seat.Seat;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

/**
 * Pushes seat changes over WebSocket (STOMP). Clients subscribe to /topic/events/{id}/seats and
 * flip the seat's colour when a message arrives, so nobody has to refresh the page.
 *
 * <p>Scaling note: the simple in-memory broker only reaches clients connected to THIS server
 * instance. With several instances you would relay through Redis pub/sub or a STOMP broker.
 */
@Component
public class SeatEventPublisher {

    private final SimpMessagingTemplate messaging;

    public SeatEventPublisher(SimpMessagingTemplate messaging) {
        this.messaging = messaging;
    }

    public static String topicFor(long eventId) {
        return "/topic/events/" + eventId + "/seats";
    }

    /** Call this AFTER the database transaction has committed, so clients never see uncommitted state. */
    public void seatChanged(Seat seat) {
        SeatUpdate update = new SeatUpdate(seat.getEventId(), seat.getId(), seat.getLabel(), seat.getStatus());
        messaging.convertAndSend(topicFor(seat.getEventId()), update);
    }
}
