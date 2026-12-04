package com.seatsurge.catalog;

import java.util.UUID;

import com.seatsurge.catalog.EventDtos.EventPage;
import com.seatsurge.catalog.EventDtos.EventResponse;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Anonymous, read-only browsing. Everything here is served from cache on the hot path. */
@RestController
@RequestMapping("/api/v1/events")
public class EventController {

    private final EventService eventService;

    public EventController(EventService eventService) {
        this.eventService = eventService;
    }

    @GetMapping
    public EventPage list(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return eventService.listOnSale(page, size);
    }

    @GetMapping("/{eventId}")
    public EventResponse get(@PathVariable UUID eventId) {
        return eventService.getPublic(eventId);
    }

    @GetMapping("/{eventId}/seats")
    public ResponseEntity<byte[]> seatMap(@PathVariable UUID eventId) {
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .body(eventService.seatMapJson(eventId));
    }
}
