package com.seatsurge.catalog;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.Version;

import org.springframework.data.domain.Persistable;

/**
 * A ticketed event. Edited rarely and by one organizer, so plain JPA with optimistic
 * locking fits: {@code @Version} turns a lost update between two admin tabs into an
 * error instead of a silent overwrite.
 *
 * <p>Seats are intentionally <em>not</em> mapped as a child collection. An arena has
 * tens of thousands of them and they change under heavy contention, so they are read
 * and written with explicit SQL in {@link SeatRepository}.
 */
@Entity
@Table(name = "events")
public class Event implements Persistable<UUID> {

    @Id
    private UUID id;

    @Column(name = "organizer_id", nullable = false, updatable = false)
    private UUID organizerId;

    @Column(nullable = false)
    private String title;

    @Column(nullable = false)
    private String description;

    @Column(nullable = false)
    private String venue;

    @Column(name = "starts_at", nullable = false)
    private Instant startsAt;

    @Column(name = "sales_start_at", nullable = false)
    private Instant salesStartAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private EventStatus status;

    @Column(name = "waiting_room_enabled", nullable = false)
    private boolean waitingRoomEnabled;

    @Column(name = "max_tickets_per_order", nullable = false)
    private int maxTicketsPerOrder;

    @Version
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Transient
    private boolean persisted;

    protected Event() {
        // for JPA
    }

    public Event(UUID id, UUID organizerId, String title, String description, String venue, Instant startsAt,
            Instant salesStartAt, boolean waitingRoomEnabled, int maxTicketsPerOrder, Instant now) {
        this.id = id;
        this.organizerId = organizerId;
        this.title = title;
        this.description = description;
        this.venue = venue;
        this.startsAt = startsAt;
        this.salesStartAt = salesStartAt;
        this.status = EventStatus.DRAFT;
        this.waitingRoomEnabled = waitingRoomEnabled;
        this.maxTicketsPerOrder = maxTicketsPerOrder;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void publish(Instant now) {
        if (status != EventStatus.DRAFT) {
            throw new IllegalStateException("Only a draft event can be published, was " + status);
        }
        this.status = EventStatus.ON_SALE;
        this.updatedAt = now;
    }

    public void close(Instant now) {
        this.status = EventStatus.CLOSED;
        this.updatedAt = now;
    }

    public boolean isOpenForSales(Instant now) {
        return status == EventStatus.ON_SALE && !now.isBefore(salesStartAt) && now.isBefore(startsAt);
    }

    @Override
    public UUID getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return !persisted;
    }

    @PostPersist
    @PostLoad
    void markPersisted() {
        this.persisted = true;
    }

    public UUID getOrganizerId() {
        return organizerId;
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public String getVenue() {
        return venue;
    }

    public Instant getStartsAt() {
        return startsAt;
    }

    public Instant getSalesStartAt() {
        return salesStartAt;
    }

    public EventStatus getStatus() {
        return status;
    }

    public boolean isWaitingRoomEnabled() {
        return waitingRoomEnabled;
    }

    public int getMaxTicketsPerOrder() {
        return maxTicketsPerOrder;
    }

    public long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
