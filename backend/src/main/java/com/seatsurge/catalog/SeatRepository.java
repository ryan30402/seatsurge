package com.seatsurge.catalog;

import java.time.Instant;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.seatsurge.catalog.EventDtos.SeatView;
import com.seatsurge.catalog.SeatLayout.NewSeat;
import com.seatsurge.common.Sql;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Seat inventory, in hand-written SQL.
 *
 * <p>This is the one table every buyer fights over, so each statement is chosen for
 * its locking behaviour rather than convenience. An ORM would hide exactly the parts
 * that matter here: which rows get locked, in what order, and whether a blocked
 * request waits or fails.
 */
@Repository
public class SeatRepository {

    /** A seat this transaction now holds a row lock on. */
    public record LockedSeat(long id, String section, String rowLabel, int seatNumber, int priceCents) {
    }

    private final JdbcClient jdbc;
    private final JdbcTemplate jdbcTemplate;

    public SeatRepository(JdbcClient jdbc, JdbcTemplate jdbcTemplate) {
        this.jdbc = jdbc;
        this.jdbcTemplate = jdbcTemplate;
    }

    /** Batched insert; with reWriteBatchedInserts the driver sends multi-row INSERTs. */
    public void insertAll(UUID eventId, List<NewSeat> seats) {
        jdbcTemplate.batchUpdate("""
                INSERT INTO seats (event_id, section, row_label, seat_number, price_cents)
                VALUES (?, ?, ?, ?, ?)
                """, seats, 1000, (ps, seat) -> {
                    ps.setObject(1, eventId);
                    ps.setString(2, seat.section());
                    ps.setString(3, seat.rowLabel());
                    ps.setInt(4, seat.seatNumber());
                    ps.setInt(5, seat.priceCents());
                });
    }

    public List<SeatView> findByEvent(UUID eventId) {
        return jdbc.sql("""
                SELECT id, section, row_label, seat_number, price_cents, status
                  FROM seats
                 WHERE event_id = :eventId
                 ORDER BY id
                """)
                .param("eventId", eventId)
                .query((rs, rowNum) -> new SeatView(
                        rs.getLong("id"),
                        rs.getString("section"),
                        rs.getString("row_label"),
                        rs.getInt("seat_number"),
                        rs.getInt("price_cents"),
                        SeatStatus.valueOf(rs.getString("status"))))
                .list();
    }

    /**
     * Row-locks the requested seats that are still available and returns them.
     *
     * <p>{@code SKIP LOCKED} is the important part. If another transaction is already
     * buying one of these seats, this query does not queue behind it: the row is simply
     * left out, the caller sees fewer rows than it asked for, and fails fast. Under an
     * on-sale spike that turns a pile-up of waiting connections into immediate rejections.
     *
     * <p>{@code ORDER BY id} makes every transaction take its locks in the same order,
     * which rules out deadlocks between overlapping multi-seat requests.
     */
    public List<LockedSeat> lockAvailable(UUID eventId, Collection<Long> seatIds) {
        return jdbc.sql("""
                SELECT id, section, row_label, seat_number, price_cents
                  FROM seats
                 WHERE event_id = :eventId AND id IN (:seatIds) AND status = 'AVAILABLE'
                 ORDER BY id
                   FOR UPDATE SKIP LOCKED
                """)
                .param("eventId", eventId)
                .param("seatIds", seatIds)
                .query((rs, rowNum) -> new LockedSeat(
                        rs.getLong("id"),
                        rs.getString("section"),
                        rs.getString("row_label"),
                        rs.getInt("seat_number"),
                        rs.getInt("price_cents")))
                .list();
    }

    /** The status predicate makes this a compare-and-set: it cannot overwrite a seat someone else took. */
    public int markHeld(UUID orderId, Collection<Long> seatIds, Instant now) {
        return jdbc.sql("""
                UPDATE seats SET status = 'HELD', order_id = :orderId, updated_at = :now
                 WHERE id IN (:seatIds) AND status = 'AVAILABLE'
                """)
                .param("orderId", orderId)
                .param("seatIds", seatIds)
                .param("now", Sql.ts(now))
                .update();
    }

    public List<Long> markSold(UUID orderId, Instant now) {
        return jdbc.sql("""
                UPDATE seats SET status = 'SOLD', updated_at = :now
                 WHERE order_id = :orderId AND status = 'HELD'
                RETURNING id
                """)
                .param("orderId", orderId)
                .param("now", Sql.ts(now))
                .query(Long.class)
                .list();
    }

    /** Returns held seats of the given orders to sale. Only HELD rows move, so a sold seat can never be freed. */
    public List<Long> release(Collection<UUID> orderIds, Instant now) {
        return jdbc.sql("""
                UPDATE seats SET status = 'AVAILABLE', order_id = NULL, updated_at = :now
                 WHERE order_id IN (:orderIds) AND status = 'HELD'
                RETURNING id
                """)
                .param("orderIds", orderIds)
                .param("now", Sql.ts(now))
                .query(Long.class)
                .list();
    }

    public Map<SeatStatus, Integer> countByStatus(UUID eventId) {
        Map<SeatStatus, Integer> counts = new EnumMap<>(SeatStatus.class);
        for (SeatStatus status : SeatStatus.values()) {
            counts.put(status, 0);
        }
        jdbc.sql("SELECT status, count(*) AS n FROM seats WHERE event_id = :eventId GROUP BY status")
                .param("eventId", eventId)
                .query((rs, rowNum) -> Map.entry(SeatStatus.valueOf(rs.getString("status")), rs.getInt("n")))
                .list()
                .forEach(entry -> counts.put(entry.getKey(), entry.getValue()));
        return counts;
    }
}
