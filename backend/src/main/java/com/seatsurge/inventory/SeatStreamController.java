package com.seatsurge.inventory;

import java.util.UUID;

import com.seatsurge.catalog.EventService;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
public class SeatStreamController {

    private final EventService eventService;
    private final SeatUpdateBroadcaster broadcaster;

    public SeatStreamController(EventService eventService, SeatUpdateBroadcaster broadcaster) {
        this.eventService = eventService;
        this.broadcaster = broadcaster;
    }

    /**
     * Public on purpose: seat availability is not secret, and the browser's EventSource
     * API cannot attach an Authorization header.
     */
    @GetMapping(path = "/api/v1/events/{eventId}/seats/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@PathVariable UUID eventId) {
        eventService.getPublic(eventId);
        return broadcaster.subscribe(eventId);
    }
}
