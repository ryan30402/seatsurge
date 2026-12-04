package com.seatsurge.outbox;

import java.time.Instant;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.json.JsonMapper;

/**
 * Records a domain event in the same database transaction as the state change it
 * describes.
 *
 * <p>The naive alternative, "commit, then send to Kafka", has a gap: if the process
 * dies between the two steps the event is lost forever, and sending first has the
 * mirror-image problem. Writing the event as a row makes it part of the commit; the
 * {@link OutboxRelay} delivers it afterwards and can retry as often as it needs to.
 */
@Component
public class OutboxWriter {

    private final OutboxRepository repository;
    private final JsonMapper json;

    public OutboxWriter(OutboxRepository repository, JsonMapper json) {
        this.repository = repository;
        this.json = json;
    }

    /** MANDATORY: appending outside a transaction would defeat the whole point, so it is an error. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(UUID messageId, String aggregateType, String aggregateId, String eventType, Object payload,
            Instant now) {
        repository.insert(new OutboxEvent(messageId, aggregateType, aggregateId, eventType,
                json.writeValueAsString(payload), now));
    }
}
