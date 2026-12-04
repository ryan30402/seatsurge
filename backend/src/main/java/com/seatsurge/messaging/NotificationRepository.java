package com.seatsurge.messaging;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.seatsurge.common.Sql;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class NotificationRepository {

    public record Notification(UUID id, UUID orderId, String kind, String message, Instant createdAt) {
    }

    private final JdbcClient jdbc;

    public NotificationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(UUID userId, UUID orderId, String kind, String message, Instant now) {
        jdbc.sql("""
                INSERT INTO notifications (id, user_id, order_id, kind, message, created_at)
                VALUES (:id, :userId, :orderId, :kind, :message, :createdAt)
                """)
                .param("id", UUID.randomUUID())
                .param("userId", userId)
                .param("orderId", orderId)
                .param("kind", kind)
                .param("message", message)
                .param("createdAt", Sql.ts(now))
                .update();
    }

    public List<Notification> findRecentByUser(UUID userId, int limit) {
        return jdbc.sql("""
                SELECT id, order_id, kind, message, created_at
                  FROM notifications
                 WHERE user_id = :userId
                 ORDER BY created_at DESC
                 LIMIT :limit
                """)
                .param("userId", userId)
                .param("limit", limit)
                .query((rs, rowNum) -> new Notification(
                        Sql.uuid(rs, "id"),
                        Sql.uuid(rs, "order_id"),
                        rs.getString("kind"),
                        rs.getString("message"),
                        Sql.instant(rs, "created_at")))
                .list();
    }
}
