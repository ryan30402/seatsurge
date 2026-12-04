package com.seatsurge.catalog;

import java.time.Instant;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EventRepository extends JpaRepository<Event, UUID> {

    /** Upcoming events on sale; served by the (status, starts_at) index. */
    Page<Event> findByStatusAndStartsAtAfterOrderByStartsAtAsc(EventStatus status, Instant after, Pageable pageable);

    Page<Event> findByOrganizerIdOrderByCreatedAtDesc(UUID organizerId, Pageable pageable);
}
