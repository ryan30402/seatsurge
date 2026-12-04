package com.seatsurge.messaging;

import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The "inbox" side of at-least-once delivery. A consumer claims a message id inside
 * the same transaction as its side effect; a redelivered message fails the claim and
 * is skipped. Claim and side effect commit or roll back together, so a message is
 * never half-applied and never applied twice.
 */
@Repository
public class ProcessedMessageRepository {

    private final JdbcClient jdbc;

    public ProcessedMessageRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** @return true if this consumer group sees the message for the first time */
    public boolean claim(String consumerGroup, UUID messageId) {
        int inserted = jdbc.sql("""
                INSERT INTO processed_messages (consumer_group, message_id)
                VALUES (:consumerGroup, :messageId)
                ON CONFLICT (consumer_group, message_id) DO NOTHING
                """)
                .param("consumerGroup", consumerGroup)
                .param("messageId", messageId)
                .update();
        return inserted == 1;
    }
}
