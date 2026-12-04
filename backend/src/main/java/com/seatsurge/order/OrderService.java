package com.seatsurge.order;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import com.seatsurge.catalog.EventDtos.EventResponse;
import com.seatsurge.catalog.EventService;
import com.seatsurge.catalog.SeatRepository;
import com.seatsurge.catalog.SeatRepository.LockedSeat;
import com.seatsurge.catalog.SeatStatus;
import com.seatsurge.common.AfterCommit;
import com.seatsurge.common.ApiException;
import com.seatsurge.common.AppProperties;
import com.seatsurge.inventory.SeatHoldStore;
import com.seatsurge.inventory.SeatUpdate;
import com.seatsurge.inventory.SeatUpdateBroadcaster;
import com.seatsurge.ops.AppMetrics;
import com.seatsurge.outbox.OutboxWriter;
import com.seatsurge.queue.WaitingRoomService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The purchase path: reserving seats, and every way a reservation can end.
 *
 * <p>Seats are protected by two layers that fail independently:
 * <ol>
 *   <li><b>Redis</b> rejects the losers of a race in memory, before they cost a database
 *       connection ({@link SeatHoldStore}).</li>
 *   <li><b>PostgreSQL</b> decides who actually owns a seat, with row locks and
 *       constraints ({@link SeatRepository}).</li>
 * </ol>
 * Transactions are opened explicitly with {@link TransactionTemplate} rather than
 * {@code @Transactional}, so it is visible at a glance that the Redis calls sit
 * <em>outside</em> the database transaction and never hold a connection while waiting
 * on the network.
 */
@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);
    private static final String AGGREGATE = "Order";
    private static final int MAX_EXPIRY_BATCHES_PER_RUN = 50;

    /** Internal signal that a seat was lost between the Redis check and the database lock. */
    private static final class SeatsUnavailableException extends RuntimeException {
        SeatsUnavailableException() {
            super("One or more seats are no longer available", null, false, false);
        }
    }

    public record OrderDetails(Order order, List<OrderItem> items) {
    }

    private final OrderRepository orders;
    private final SeatRepository seats;
    private final SeatHoldStore holdStore;
    private final SeatUpdateBroadcaster broadcaster;
    private final EventService eventService;
    private final WaitingRoomService waitingRoom;
    private final OutboxWriter outbox;
    private final TransactionTemplate transaction;
    private final AppMetrics metrics;
    private final Clock clock;
    private final AppProperties.Holds holdSettings;
    private final int expiryBatchSize;

    public OrderService(OrderRepository orders, SeatRepository seats, SeatHoldStore holdStore,
            SeatUpdateBroadcaster broadcaster, EventService eventService, WaitingRoomService waitingRoom,
            OutboxWriter outbox, TransactionTemplate transaction, AppMetrics metrics, Clock clock,
            AppProperties properties) {
        this.orders = orders;
        this.seats = seats;
        this.holdStore = holdStore;
        this.broadcaster = broadcaster;
        this.eventService = eventService;
        this.waitingRoom = waitingRoom;
        this.outbox = outbox;
        this.transaction = transaction;
        this.metrics = metrics;
        this.clock = clock;
        this.holdSettings = properties.holds();
        this.expiryBatchSize = properties.expiry().batchSize();
    }

    // ------------------------------------------------------------------ reserve

    /**
     * Reserves seats for a buyer and returns the unpaid order that owns them.
     *
     * @param idempotencyKey chosen by the client per purchase attempt. A retry with the
     *                       same key (double click, flaky network) returns the original
     *                       order instead of trying to reserve twice.
     */
    public OrderDetails placeHold(UUID userId, UUID eventId, List<Long> requestedSeatIds, String idempotencyKey) {
        long startNanos = System.nanoTime();

        Optional<Order> replay = orders.findByIdempotencyKey(userId, idempotencyKey);
        if (replay.isPresent()) {
            metrics.holdAttempt("replayed", startNanos);
            return details(sameRequestOrThrow(replay.get(), eventId));
        }

        Instant now = clock.instant();
        EventResponse event = eventService.find(eventId);
        List<Long> seatIds = requestedSeatIds.stream().distinct().sorted().toList();
        validate(event, seatIds, userId, now, startNanos);

        // Layer 1: Redis. Losers of the race stop here.
        UUID orderId = UUID.randomUUID();
        Duration markerTtl = holdSettings.ttl().plus(holdSettings.redisGrace());
        if (holdStore.tryHold(eventId, seatIds, orderId, markerTtl) == SeatHoldStore.Result.TAKEN) {
            // The seats may have been taken by this very request's twin (a retry that overtook
            // us and already committed). If so, answer with its order instead of an error.
            Optional<Order> twin = orders.findByIdempotencyKey(userId, idempotencyKey);
            if (twin.isPresent()) {
                metrics.holdAttempt("replayed", startNanos);
                return details(sameRequestOrThrow(twin.get(), eventId));
            }
            metrics.holdAttempt("rejected_redis", startNanos);
            throw seatUnavailable();
        }

        // Layer 2: PostgreSQL. The only place a seat changes owner.
        Order order = new Order(orderId, userId, eventId, OrderStatus.PENDING, 0, idempotencyKey,
                now.plus(holdSettings.ttl()), now, now, null);
        try {
            Order created = transaction.execute(status -> reserveInTransaction(order, seatIds));
            metrics.holdAttempt("success", startNanos);
            return details(created);
        } catch (SeatsUnavailableException e) {
            holdStore.release(eventId, seatIds, orderId);
            metrics.holdAttempt("rejected_db", startNanos);
            throw seatUnavailable();
        } catch (DataIntegrityViolationException e) {
            holdStore.release(eventId, seatIds, orderId);
            metrics.holdAttempt("duplicate", startNanos);
            // Either a concurrent retry with the same key won the insert (return its order),
            // or the buyer already has an unpaid order for this event.
            Optional<Order> winner = orders.findByIdempotencyKey(userId, idempotencyKey);
            if (winner.isPresent()) {
                return details(sameRequestOrThrow(winner.get(), eventId));
            }
            throw ApiException.conflict("PENDING_ORDER_EXISTS",
                    "You already have an unpaid order for this event. Pay or cancel it first.");
        } catch (RuntimeException e) {
            holdStore.release(eventId, seatIds, orderId);
            throw e;
        }
    }

    private Order reserveInTransaction(Order draft, List<Long> seatIds) {
        List<LockedSeat> locked = seats.lockAvailable(draft.eventId(), seatIds);
        if (locked.size() != seatIds.size()) {
            // Some seat is held, sold, or locked by a competing transaction right now.
            throw new SeatsUnavailableException();
        }
        int totalCents = locked.stream().mapToInt(LockedSeat::priceCents).sum();
        Order order = new Order(draft.id(), draft.userId(), draft.eventId(), OrderStatus.PENDING, totalCents,
                draft.idempotencyKey(), draft.expiresAt(), draft.createdAt(), draft.updatedAt(), null);

        orders.insert(order);
        int held = seats.markHeld(order.id(), seatIds, order.createdAt());
        if (held != seatIds.size()) {
            // Unreachable while we hold the row locks; if it ever fires, roll back rather than oversell.
            throw new IllegalStateException("Locked " + seatIds.size() + " seats but updated " + held);
        }
        orders.insertItems(order.id(), locked);
        appendEvent(OrderEvent.TYPE_PLACED, order, seatIds, order.createdAt());

        AfterCommit.run(() -> broadcaster.publish(new SeatUpdate(order.eventId(), seatIds, SeatStatus.HELD)));
        return order;
    }

    private void validate(EventResponse event, List<Long> seatIds, UUID userId, Instant now, long startNanos) {
        if (!event.isOpenForSales(now)) {
            metrics.holdAttempt("invalid", startNanos);
            throw ApiException.conflict("EVENT_NOT_ON_SALE", "Tickets for this event are not on sale right now");
        }
        if (seatIds.isEmpty() || seatIds.size() > event.maxTicketsPerOrder()) {
            metrics.holdAttempt("invalid", startNanos);
            throw ApiException.badRequest("INVALID_SEAT_COUNT",
                    "Choose between 1 and " + event.maxTicketsPerOrder() + " seats");
        }
        if (event.waitingRoomEnabled() && !waitingRoom.isAdmitted(event.id(), userId)) {
            metrics.holdAttempt("not_admitted", startNanos);
            throw ApiException.forbidden("NOT_ADMITTED", "Join the waiting room and wait for your turn");
        }
    }

    // ------------------------------------------------------------------ confirm

    /**
     * Turns a pending order into a purchase. Must be called inside a transaction that
     * already holds the order's row lock (see {@code PaymentService}).
     */
    public void confirmLocked(Order order, Instant now) {
        if (orders.markConfirmed(order.id(), now) != 1) {
            throw new IllegalStateException("Order " + order.id() + " is not pending");
        }
        List<Long> sold = seats.markSold(order.id(), now);
        appendEvent(OrderEvent.TYPE_CONFIRMED, order, sold, now);

        AfterCommit.run(() -> {
            holdStore.markSold(order.eventId(), sold, holdSettings.soldMarkerTtl());
            broadcaster.publish(new SeatUpdate(order.eventId(), sold, SeatStatus.SOLD));
            metrics.orderClosed(OrderStatus.CONFIRMED.name(), 1);
        });
    }

    /** Records that a payment succeeded for an order that no longer holds its seats. */
    public void requestRefundLocked(Order order, Instant now) {
        appendEvent(OrderEvent.TYPE_REFUND_REQUESTED, order, List.of(), now);
    }

    // ------------------------------------------------------------------ release

    public OrderDetails cancel(UUID userId, UUID orderId) {
        transaction.executeWithoutResult(status -> {
            Order order = orders.findByIdForUpdate(orderId)
                    .filter(found -> found.userId().equals(userId))
                    .orElseThrow(() -> ApiException.notFound("Order"));
            if (!order.isPending()) {
                throw ApiException.conflict("ORDER_NOT_PENDING", "Only an unpaid order can be cancelled");
            }
            closeLocked(List.of(order), OrderStatus.CANCELLED, clock.instant());
        });
        return get(userId, orderId);
    }

    /**
     * Expires unpaid orders whose hold has run out and puts their seats back on sale.
     * Safe to run on every instance at once.
     *
     * @return number of orders expired
     */
    public int expireDueOrders() {
        int total = 0;
        for (int batch = 0; batch < MAX_EXPIRY_BATCHES_PER_RUN; batch++) {
            Integer expired = transaction.execute(status -> {
                Instant now = clock.instant();
                List<Order> due = orders.claimExpired(now, expiryBatchSize);
                if (!due.isEmpty()) {
                    closeLocked(due, OrderStatus.EXPIRED, now);
                }
                return due.size();
            });
            int count = expired == null ? 0 : expired;
            total += count;
            if (count < expiryBatchSize) {
                break;
            }
        }
        if (total > 0) {
            log.info("Expired {} unpaid orders", total);
        }
        return total;
    }

    /** Closes orders whose rows this transaction has locked, and frees their seats. */
    private void closeLocked(List<Order> locked, OrderStatus status, Instant now) {
        List<UUID> orderIds = locked.stream().map(Order::id).toList();
        // Seat ids come from the item snapshot: once released, a seat row no longer points at its order.
        Map<UUID, List<Long>> seatIdsByOrder = seatIdsByOrder(orderIds);

        int closed = orders.markClosed(orderIds, status, now);
        if (closed != orderIds.size()) {
            throw new IllegalStateException("Expected to close " + orderIds.size() + " orders, closed " + closed);
        }
        seats.release(orderIds, now);

        String eventType = status == OrderStatus.EXPIRED ? OrderEvent.TYPE_EXPIRED : OrderEvent.TYPE_CANCELLED;
        for (Order order : locked) {
            appendEvent(eventType, order, seatIdsByOrder.getOrDefault(order.id(), List.of()), now);
        }

        AfterCommit.run(() -> {
            for (Order order : locked) {
                List<Long> seatIds = seatIdsByOrder.getOrDefault(order.id(), List.of());
                holdStore.release(order.eventId(), seatIds, order.id());
                broadcaster.publish(new SeatUpdate(order.eventId(), seatIds, SeatStatus.AVAILABLE));
            }
            metrics.orderClosed(status.name(), locked.size());
        });
    }

    // ------------------------------------------------------------------ read

    public OrderDetails get(UUID userId, UUID orderId) {
        Order order = orders.findById(orderId)
                .filter(found -> found.userId().equals(userId))
                // 404 for someone else's order too: ids must not be probeable.
                .orElseThrow(() -> ApiException.notFound("Order"));
        return details(order);
    }

    public List<OrderDetails> list(UUID userId, int page, int size) {
        List<Order> found = orders.findByUser(userId, size, page * size);
        Map<UUID, List<OrderItem>> items = orders.findItems(found.stream().map(Order::id).toList()).stream()
                .collect(Collectors.groupingBy(OrderItem::orderId));
        // One query for all items instead of one per order (the N+1 trap).
        return found.stream().map(order -> new OrderDetails(order, items.getOrDefault(order.id(), List.of()))).toList();
    }

    public long count(UUID userId) {
        return orders.countByUser(userId);
    }

    // ------------------------------------------------------------------ helpers

    private OrderDetails details(Order order) {
        return new OrderDetails(order, orders.findItems(List.of(order.id())));
    }

    private Map<UUID, List<Long>> seatIdsByOrder(Collection<UUID> orderIds) {
        return orders.findItems(orderIds).stream().collect(
                Collectors.groupingBy(OrderItem::orderId, Collectors.mapping(OrderItem::seatId, Collectors.toList())));
    }

    private void appendEvent(String type, Order order, List<Long> seatIds, Instant now) {
        UUID messageId = UUID.randomUUID();
        outbox.append(messageId, AGGREGATE, order.id().toString(), type,
                new OrderEvent(messageId, type, order.id(), order.userId(), order.eventId(), seatIds,
                        order.totalCents(), now),
                now);
    }

    private static Order sameRequestOrThrow(Order existing, UUID eventId) {
        if (!existing.eventId().equals(eventId)) {
            throw ApiException.conflict("IDEMPOTENCY_KEY_REUSED",
                    "This Idempotency-Key was already used for a different request");
        }
        return existing;
    }

    private static ApiException seatUnavailable() {
        return ApiException.conflict("SEAT_UNAVAILABLE", "One or more of the selected seats were just taken");
    }
}
