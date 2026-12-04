package com.seatsurge.catalog;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.seatsurge.auth.AuthenticatedUser;
import com.seatsurge.catalog.EventDtos.CreateEventRequest;
import com.seatsurge.catalog.EventDtos.EventPage;
import com.seatsurge.catalog.EventDtos.EventResponse;
import com.seatsurge.catalog.EventDtos.EventStatsResponse;
import com.seatsurge.catalog.EventDtos.SeatMapResponse;
import com.seatsurge.catalog.SalesStatsRepository.SalesStats;
import com.seatsurge.catalog.SeatLayout.NewSeat;
import com.seatsurge.common.AfterCommit;
import com.seatsurge.common.ApiException;
import com.seatsurge.common.JsonCache;
import com.seatsurge.common.PageResponse;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.json.JsonMapper;

@Service
public class EventService {

    /*
     * Three read paths, three freshness budgets. Listings and details change a few times
     * in an event's life, so they can be cached for a while. The seat map changes
     * constantly, but during an on-sale thousands of clients ask for the same map every
     * second; caching it for one second collapses those into a single query, and live
     * updates over SSE cover the gap.
     */
    private static final Duration LIST_TTL = Duration.ofSeconds(15);
    private static final Duration DETAIL_TTL = Duration.ofSeconds(60);
    private static final Duration SEAT_MAP_TTL = Duration.ofSeconds(1);
    private static final int MAX_PAGE_SIZE = 50;
    private static final int DEFAULT_MAX_TICKETS = 4;

    private final EventRepository events;
    private final SeatRepository seats;
    private final SalesStatsRepository salesStats;
    private final JsonCache cache;
    private final JsonMapper json;
    private final Clock clock;

    public EventService(EventRepository events, SeatRepository seats, SalesStatsRepository salesStats,
            JsonCache cache, JsonMapper json, Clock clock) {
        this.events = events;
        this.seats = seats;
        this.salesStats = salesStats;
        this.cache = cache;
        this.json = json;
        this.clock = clock;
    }

    @Transactional
    public EventResponse create(AuthenticatedUser organizer, CreateEventRequest request) {
        if (request.salesStartAt().isAfter(request.startsAt())) {
            throw ApiException.badRequest("INVALID_SCHEDULE", "Sales must start before the event does");
        }
        List<NewSeat> layout = SeatLayout.generate(request.sections());
        Event event = new Event(
                UUID.randomUUID(),
                organizer.id(),
                request.title().trim(),
                request.description() == null ? "" : request.description(),
                request.venue().trim(),
                request.startsAt(),
                request.salesStartAt(),
                Boolean.TRUE.equals(request.waitingRoomEnabled()),
                request.maxTicketsPerOrder() == null ? DEFAULT_MAX_TICKETS : request.maxTicketsPerOrder(),
                clock.instant());
        // Flush so the event row exists before the JDBC batch inserts seats that reference it.
        events.saveAndFlush(event);
        seats.insertAll(event.getId(), layout);
        return EventResponse.of(event);
    }

    @Transactional
    public EventResponse publish(UUID eventId, AuthenticatedUser caller) {
        Event event = requireOwned(eventId, caller);
        if (event.getStatus() != EventStatus.DRAFT) {
            throw ApiException.conflict("EVENT_NOT_DRAFT", "Only a draft event can be published");
        }
        // Managed entity: the change is written at commit by dirty checking, guarded by @Version.
        event.publish(clock.instant());
        AfterCommit.run(() -> cache.evict(detailKey(eventId)));
        return EventResponse.of(event);
    }

    /** Any event by id, drafts included. Callers on the purchase path decide what a draft means. */
    public EventResponse find(UUID eventId) {
        EventResponse event = cache.getOrLoad(detailKey(eventId), EventResponse.class, DETAIL_TTL,
                () -> events.findById(eventId).map(EventResponse::of).orElse(null));
        if (event == null) {
            throw ApiException.notFound("Event");
        }
        return event;
    }

    /** What an anonymous visitor may see: drafts look like they do not exist. */
    public EventResponse getPublic(UUID eventId) {
        EventResponse event = find(eventId);
        if (event.status() == EventStatus.DRAFT) {
            throw ApiException.notFound("Event");
        }
        return event;
    }

    public EventPage listOnSale(int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.clamp(size, 1, MAX_PAGE_SIZE);
        return cache.getOrLoad("events:onsale:" + safePage + ":" + safeSize, EventPage.class, LIST_TTL, () -> {
            Page<Event> result = events.findByStatusAndStartsAtAfterOrderByStartsAtAsc(
                    EventStatus.ON_SALE, clock.instant(), PageRequest.of(safePage, safeSize));
            return new EventPage(result.map(EventResponse::of).getContent(), safePage, safeSize,
                    result.getTotalElements());
        });
    }

    public PageResponse<EventResponse> listOwned(AuthenticatedUser organizer, int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.clamp(size, 1, MAX_PAGE_SIZE);
        Page<Event> result =
                events.findByOrganizerIdOrderByCreatedAtDesc(organizer.id(), PageRequest.of(safePage, safeSize));
        return new PageResponse<>(result.map(EventResponse::of).getContent(), safePage, safeSize,
                result.getTotalElements());
    }

    /** The seat map as ready-to-send JSON bytes, so a cache hit skips serialisation entirely. */
    public byte[] seatMapJson(UUID eventId) {
        getPublic(eventId);
        String body = cache.getOrLoadRaw("seatmap:" + eventId, SEAT_MAP_TTL,
                () -> json.writeValueAsString(new SeatMapResponse(eventId, seats.findByEvent(eventId))));
        return body.getBytes(StandardCharsets.UTF_8);
    }

    @Transactional(readOnly = true)
    public EventStatsResponse stats(UUID eventId, AuthenticatedUser caller) {
        requireOwned(eventId, caller);
        Map<SeatStatus, Integer> counts = seats.countByStatus(eventId);
        SalesStats sales = salesStats.find(eventId);
        return new EventStatsResponse(eventId, counts.get(SeatStatus.AVAILABLE), counts.get(SeatStatus.HELD),
                counts.get(SeatStatus.SOLD), sales.ticketsSold(), sales.revenueCents());
    }

    private Event requireOwned(UUID eventId, AuthenticatedUser caller) {
        Event event = events.findById(eventId).orElseThrow(() -> ApiException.notFound("Event"));
        if (!event.getOrganizerId().equals(caller.id()) && !caller.isAdmin()) {
            // 404 rather than 403: do not confirm that someone else's draft exists.
            throw ApiException.notFound("Event");
        }
        return event;
    }

    private static String detailKey(UUID eventId) {
        return "event:" + eventId;
    }
}
