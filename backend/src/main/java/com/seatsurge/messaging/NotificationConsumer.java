package com.seatsurge.messaging;

import java.util.Locale;

import com.seatsurge.order.OrderEvent;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.json.JsonMapper;

/**
 * Tells buyers what happened to their order. In this project "sending an email" is a
 * row in {@code notifications}; a real system would call a mail provider here.
 *
 * <p>This is why the work is behind Kafka at all: a slow or failing mail provider must
 * never slow down or fail a purchase. The checkout commits, the event is durable, and
 * this consumer catches up whenever it can.
 */
@Component
public class NotificationConsumer {

    static final String GROUP = "seatsurge-notifications";
    private static final Logger log = LoggerFactory.getLogger(NotificationConsumer.class);

    private final ProcessedMessageRepository processed;
    private final NotificationRepository notifications;
    private final JsonMapper json;

    public NotificationConsumer(ProcessedMessageRepository processed, NotificationRepository notifications,
            JsonMapper json) {
        this.processed = processed;
        this.notifications = notifications;
        this.json = json;
    }

    @KafkaListener(topics = Topics.ORDERS, groupId = GROUP)
    @Transactional
    public void onOrderEvent(String payload) {
        OrderEvent event = json.readValue(payload, OrderEvent.class);
        String message = messageFor(event);
        if (message == null) {
            return;
        }
        if (!processed.claim(GROUP, event.messageId())) {
            log.debug("Skipping duplicate delivery of {}", event.messageId());
            return;
        }
        notifications.insert(event.userId(), event.orderId(), event.type(), message, event.occurredAt());
    }

    private static String messageFor(OrderEvent event) {
        return switch (event.type()) {
            case OrderEvent.TYPE_CONFIRMED -> String.format(Locale.ROOT,
                    "Your order is confirmed: %d ticket(s), total $%.2f.",
                    event.seatIds().size(), event.totalCents() / 100.0);
            case OrderEvent.TYPE_EXPIRED ->
                    "Your reservation expired before payment and the seats were released.";
            case OrderEvent.TYPE_REFUND_REQUESTED ->
                    "Your payment arrived after the reservation expired. A refund has been issued.";
            default -> null;
        };
    }
}
