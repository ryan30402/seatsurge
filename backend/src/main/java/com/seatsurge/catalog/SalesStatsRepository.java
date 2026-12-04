package com.seatsurge.catalog;

import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Sales read model. Written only by the Kafka consumer, read by the organizer dashboard. */
@Repository
public class SalesStatsRepository {

    public record SalesStats(int ticketsSold, long revenueCents) {
        static final SalesStats NONE = new SalesStats(0, 0);
    }

    private final JdbcClient jdbc;

    public SalesStatsRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public SalesStats find(UUID eventId) {
        return jdbc.sql("SELECT tickets_sold, revenue_cents FROM event_sales_stats WHERE event_id = :eventId")
                .param("eventId", eventId)
                .query((rs, rowNum) -> new SalesStats(rs.getInt("tickets_sold"), rs.getLong("revenue_cents")))
                .optional()
                .orElse(SalesStats.NONE);
    }

    /** Upsert with an in-database increment, so concurrent consumers cannot lose an update. */
    public void add(UUID eventId, int tickets, long revenueCents) {
        jdbc.sql("""
                INSERT INTO event_sales_stats (event_id, tickets_sold, revenue_cents)
                VALUES (:eventId, :tickets, :revenueCents)
                ON CONFLICT (event_id) DO UPDATE
                   SET tickets_sold  = event_sales_stats.tickets_sold + EXCLUDED.tickets_sold,
                       revenue_cents = event_sales_stats.revenue_cents + EXCLUDED.revenue_cents,
                       updated_at    = now()
                """)
                .param("eventId", eventId)
                .param("tickets", tickets)
                .param("revenueCents", revenueCents)
                .update();
    }
}
