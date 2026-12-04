package com.seatsurge.catalog;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Request and response shapes for the catalog API. Entities never cross the HTTP boundary. */
public final class EventDtos {

    private EventDtos() {
    }

    /*
     * Request fields are wrapper types on purpose. Jackson 3 refuses to bind a missing or
     * null JSON value to a primitive, which would surface as an opaque "malformed body"
     * error. With wrappers the value arrives as null and Bean Validation reports exactly
     * which field is missing.
     */
    public record SectionSpec(
            @NotBlank @Size(max = 40) String name,
            @NotNull @Min(1) @Max(500) Integer rows,
            @NotNull @Min(1) @Max(500) Integer seatsPerRow,
            @NotNull @Min(0) @Max(10_000_000) Integer priceCents) {
    }

    public record CreateEventRequest(
            @NotBlank @Size(max = 200) String title,
            @Size(max = 5000) String description,
            @NotBlank @Size(max = 200) String venue,
            @NotNull @Future Instant startsAt,
            @NotNull Instant salesStartAt,
            Boolean waitingRoomEnabled,
            @Min(1) @Max(10) Integer maxTicketsPerOrder,
            @NotEmpty @Size(max = 30) List<@Valid SectionSpec> sections) {
    }

    public record EventResponse(
            UUID id,
            UUID organizerId,
            String title,
            String description,
            String venue,
            Instant startsAt,
            Instant salesStartAt,
            EventStatus status,
            boolean waitingRoomEnabled,
            int maxTicketsPerOrder) {

        public static EventResponse of(Event event) {
            return new EventResponse(event.getId(), event.getOrganizerId(), event.getTitle(), event.getDescription(),
                    event.getVenue(), event.getStartsAt(), event.getSalesStartAt(), event.getStatus(),
                    event.isWaitingRoomEnabled(), event.getMaxTicketsPerOrder());
        }

        public boolean isOpenForSales(Instant now) {
            return status == EventStatus.ON_SALE && !now.isBefore(salesStartAt) && now.isBefore(startsAt);
        }
    }

    /** Concrete (non-generic) page type so it round-trips through the JSON cache without type tokens. */
    public record EventPage(List<EventResponse> items, int page, int size, long total) {
    }

    public record SeatView(long id, String section, String row, int number, int priceCents, SeatStatus status) {
    }

    public record SeatMapResponse(UUID eventId, List<SeatView> seats) {
    }

    public record EventStatsResponse(
            UUID eventId,
            int available,
            int held,
            int sold,
            int ticketsSold,
            long revenueCents) {
    }
}
