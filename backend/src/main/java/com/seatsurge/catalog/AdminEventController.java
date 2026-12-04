package com.seatsurge.catalog;

import java.util.UUID;

import jakarta.validation.Valid;

import com.seatsurge.auth.AuthenticatedUser;
import com.seatsurge.catalog.EventDtos.CreateEventRequest;
import com.seatsurge.catalog.EventDtos.EventResponse;
import com.seatsurge.catalog.EventDtos.EventStatsResponse;
import com.seatsurge.common.PageResponse;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Organizer back office. The whole /admin prefix requires ORGANIZER or ADMIN (see SecurityConfig). */
@RestController
@RequestMapping("/api/v1/admin/events")
public class AdminEventController {

    private final EventService eventService;

    public AdminEventController(EventService eventService) {
        this.eventService = eventService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public EventResponse create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateEventRequest request) {
        return eventService.create(AuthenticatedUser.from(jwt), request);
    }

    @GetMapping
    public PageResponse<EventResponse> listOwned(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return eventService.listOwned(AuthenticatedUser.from(jwt), page, size);
    }

    @PostMapping("/{eventId}/publish")
    public EventResponse publish(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID eventId) {
        return eventService.publish(eventId, AuthenticatedUser.from(jwt));
    }

    @GetMapping("/{eventId}/stats")
    public EventStatsResponse stats(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID eventId) {
        return eventService.stats(eventId, AuthenticatedUser.from(jwt));
    }
}
