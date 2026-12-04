package com.seatsurge.order;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.seatsurge.catalog.SeatRepository.LockedSeat;
import com.seatsurge.common.Sql;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class OrderRepository {

    private static final String COLUMNS = """
            id, user_id, event_id, status, total_cents, idempotency_key,
            expires_at, created_at, updated_at, confirmed_at""";

    private final JdbcClient jdbc;
    private final JdbcTemplate jdbcTemplate;

    public OrderRepository(JdbcClient jdbc, JdbcTemplate jdbcTemplate) {
        this.jdbc = jdbc;
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Fails with a duplicate-key error if the buyer already used this idempotency key,
     * or already has an unpaid order for the event. Both rules live in unique indexes,
     * so they hold even when two requests race.
     */
    public void insert(Order order) {
        jdbc.sql("""
                INSERT INTO orders (id, user_id, event_id, status, total_cents, idempotency_key,
                                    expires_at, created_at, updated_at)
                VALUES (:id, :userId, :eventId, :status, :totalCents, :idempotencyKey,
                        :expiresAt, :createdAt, :updatedAt)
                """)
                .param("id", order.id())
                .param("userId", order.userId())
                .param("eventId", order.eventId())
                .param("status", order.status().name())
                .param("totalCents", order.totalCents())
                .param("idempotencyKey", order.idempotencyKey())
                .param("expiresAt", Sql.ts(order.expiresAt()))
                .param("createdAt", Sql.ts(order.createdAt()))
                .param("updatedAt", Sql.ts(order.updatedAt()))
                .update();
    }

    public void insertItems(UUID orderId, List<LockedSeat> seats) {
        jdbcTemplate.batchUpdate("""
                INSERT INTO order_items (order_id, seat_id, section, row_label, seat_number, price_cents)
                VALUES (?, ?, ?, ?, ?, ?)
                """, seats, seats.size(), (ps, seat) -> {
                    ps.setObject(1, orderId);
                    ps.setLong(2, seat.id());
                    ps.setString(3, seat.section());
                    ps.setString(4, seat.rowLabel());
                    ps.setInt(5, seat.seatNumber());
                    ps.setInt(6, seat.priceCents());
                });
    }

    public Optional<Order> findById(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM orders WHERE id = :id")
                .param("id", id)
                .query(OrderRepository::mapOrder)
                .optional();
    }

    /** Takes the row lock that serialises every state transition of this order. */
    public Optional<Order> findByIdForUpdate(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM orders WHERE id = :id FOR UPDATE")
                .param("id", id)
                .query(OrderRepository::mapOrder)
                .optional();
    }

    public Optional<Order> findByIdempotencyKey(UUID userId, String idempotencyKey) {
        return jdbc.sql("SELECT " + COLUMNS
                + " FROM orders WHERE user_id = :userId AND idempotency_key = :idempotencyKey")
                .param("userId", userId)
                .param("idempotencyKey", idempotencyKey)
                .query(OrderRepository::mapOrder)
                .optional();
    }

    public List<Order> findByUser(UUID userId, int limit, int offset) {
        return jdbc.sql("SELECT " + COLUMNS + """
                  FROM orders
                 WHERE user_id = :userId
                 ORDER BY created_at DESC
                 LIMIT :limit OFFSET :offset
                """)
                .param("userId", userId)
                .param("limit", limit)
                .param("offset", offset)
                .query(OrderRepository::mapOrder)
                .list();
    }

    public long countByUser(UUID userId) {
        return jdbc.sql("SELECT count(*) FROM orders WHERE user_id = :userId")
                .param("userId", userId)
                .query(Long.class)
                .single();
    }

    public List<OrderItem> findItems(Collection<UUID> orderIds) {
        if (orderIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                SELECT order_id, seat_id, section, row_label, seat_number, price_cents
                  FROM order_items
                 WHERE order_id IN (:orderIds)
                 ORDER BY order_id, seat_id
                """)
                .param("orderIds", orderIds)
                .query((rs, rowNum) -> new OrderItem(
                        Sql.uuid(rs, "order_id"),
                        rs.getLong("seat_id"),
                        rs.getString("section"),
                        rs.getString("row_label"),
                        rs.getInt("seat_number"),
                        rs.getInt("price_cents")))
                .list();
    }

    /** @return 1 if the order moved PENDING -> CONFIRMED, 0 if it was no longer pending */
    public int markConfirmed(UUID id, Instant now) {
        return jdbc.sql("""
                UPDATE orders SET status = 'CONFIRMED', confirmed_at = :now, updated_at = :now
                 WHERE id = :id AND status = 'PENDING'
                """)
                .param("id", id)
                .param("now", Sql.ts(now))
                .update();
    }

    /** Moves pending orders to CANCELLED or EXPIRED. @return how many actually moved */
    public int markClosed(Collection<UUID> ids, OrderStatus status, Instant now) {
        return jdbc.sql("""
                UPDATE orders SET status = :status, updated_at = :now
                 WHERE id IN (:ids) AND status = 'PENDING'
                """)
                .param("ids", ids)
                .param("status", status.name())
                .param("now", Sql.ts(now))
                .update();
    }

    /**
     * Claims a batch of unpaid orders whose time is up, locking them for this transaction.
     *
     * <p>{@code SKIP LOCKED} is what lets several instances run the reaper at once with
     * no coordination: each claims a disjoint batch. It also makes the reaper step around
     * an order that a payment webhook is confirming right now, instead of blocking on it.
     */
    public List<Order> claimExpired(Instant now, int limit) {
        return jdbc.sql("SELECT " + COLUMNS + """
                  FROM orders
                 WHERE status = 'PENDING' AND expires_at <= :now
                 ORDER BY expires_at
                 LIMIT :limit
                   FOR UPDATE SKIP LOCKED
                """)
                .param("now", Sql.ts(now))
                .param("limit", limit)
                .query(OrderRepository::mapOrder)
                .list();
    }

    private static Order mapOrder(ResultSet rs, int rowNum) throws SQLException {
        return new Order(
                Sql.uuid(rs, "id"),
                Sql.uuid(rs, "user_id"),
                Sql.uuid(rs, "event_id"),
                OrderStatus.valueOf(rs.getString("status")),
                rs.getInt("total_cents"),
                rs.getString("idempotency_key"),
                Sql.instant(rs, "expires_at"),
                Sql.instant(rs, "created_at"),
                Sql.instant(rs, "updated_at"),
                Sql.instant(rs, "confirmed_at"));
    }
}
