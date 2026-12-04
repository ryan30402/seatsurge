package com.seatsurge.payment;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.seatsurge.common.Sql;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class PaymentRepository {

    private static final String COLUMNS = "id, order_id, status, amount_cents, created_at, updated_at";

    private final JdbcClient jdbc;

    public PaymentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(Payment payment) {
        jdbc.sql("""
                INSERT INTO payments (id, order_id, status, amount_cents, created_at, updated_at)
                VALUES (:id, :orderId, :status, :amountCents, :createdAt, :updatedAt)
                """)
                .param("id", payment.id())
                .param("orderId", payment.orderId())
                .param("status", payment.status().name())
                .param("amountCents", payment.amountCents())
                .param("createdAt", Sql.ts(payment.createdAt()))
                .param("updatedAt", Sql.ts(payment.updatedAt()))
                .update();
    }

    public Optional<Payment> findById(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM payments WHERE id = :id")
                .param("id", id)
                .query(PaymentRepository::mapPayment)
                .optional();
    }

    public Optional<Payment> findByIdForUpdate(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM payments WHERE id = :id FOR UPDATE")
                .param("id", id)
                .query(PaymentRepository::mapPayment)
                .optional();
    }

    /** The payment a buyer can still complete for this order, if they already started one. */
    public Optional<Payment> findInitiatedByOrder(UUID orderId) {
        return jdbc.sql("SELECT " + COLUMNS + """
                  FROM payments
                 WHERE order_id = :orderId AND status = 'INITIATED'
                 ORDER BY created_at DESC
                 LIMIT 1
                """)
                .param("orderId", orderId)
                .query(PaymentRepository::mapPayment)
                .optional();
    }

    public void updateStatus(UUID id, PaymentStatus status, Instant now) {
        jdbc.sql("UPDATE payments SET status = :status, updated_at = :now WHERE id = :id")
                .param("id", id)
                .param("status", status.name())
                .param("now", Sql.ts(now))
                .update();
    }

    /**
     * Remembers that a provider event was processed.
     *
     * @return false if this event id was already recorded, i.e. this delivery is a duplicate.
     *         {@code ON CONFLICT DO NOTHING} reports that as "0 rows" instead of raising an
     *         error, which would abort the surrounding transaction.
     */
    public boolean recordWebhookEvent(String providerEventId, UUID paymentId, String eventType) {
        int inserted = jdbc.sql("""
                INSERT INTO payment_webhook_events (provider_event_id, payment_id, event_type)
                VALUES (:providerEventId, :paymentId, :eventType)
                ON CONFLICT (provider_event_id) DO NOTHING
                """)
                .param("providerEventId", providerEventId)
                .param("paymentId", paymentId)
                .param("eventType", eventType)
                .update();
        return inserted == 1;
    }

    private static Payment mapPayment(ResultSet rs, int rowNum) throws SQLException {
        return new Payment(
                Sql.uuid(rs, "id"),
                Sql.uuid(rs, "order_id"),
                PaymentStatus.valueOf(rs.getString("status")),
                rs.getInt("amount_cents"),
                Sql.instant(rs, "created_at"),
                Sql.instant(rs, "updated_at"));
    }
}
