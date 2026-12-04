package com.seatsurge.messaging;

import com.seatsurge.catalog.SalesStatsRepository;
import com.seatsurge.order.OrderEvent;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.json.JsonMapper;

/**
 * Maintains the organizer's sales dashboard as a separate read model.
 *
 * <p>A second consumer group on the same topic: it gets its own copy of every event
 * and its own offsets, entirely independent of notifications. Adding another feature
 * that reacts to orders means adding a consumer, not touching the checkout code.
 */
@Component
public class SalesStatsConsumer {

    static final String GROUP = "seatsurge-sales-stats";

    private final ProcessedMessageRepository processed;
    private final SalesStatsRepository salesStats;
    private final JsonMapper json;

    public SalesStatsConsumer(ProcessedMessageRepository processed, SalesStatsRepository salesStats,
            JsonMapper json) {
        this.processed = processed;
        this.salesStats = salesStats;
        this.json = json;
    }

    @KafkaListener(topics = Topics.ORDERS, groupId = GROUP)
    @Transactional
    public void onOrderEvent(String payload) {
        OrderEvent event = json.readValue(payload, OrderEvent.class);
        if (!OrderEvent.TYPE_CONFIRMED.equals(event.type())) {
            return;
        }
        // Without this claim a redelivered event would count the same sale twice.
        if (!processed.claim(GROUP, event.messageId())) {
            return;
        }
        salesStats.add(event.eventId(), event.seatIds().size(), event.totalCents());
    }
}
