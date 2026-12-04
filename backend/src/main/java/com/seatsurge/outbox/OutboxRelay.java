package com.seatsurge.outbox;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;

import com.seatsurge.common.AppProperties;
import com.seatsurge.messaging.Topics;
import com.seatsurge.ops.AppMetrics;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Polls the outbox table and publishes pending events to Kafka.
 *
 * <p>Delivery is <b>at least once</b>: a batch is marked published only after Kafka has
 * acknowledged every record, so a crash in between re-sends the batch on the next
 * tick. Consumers therefore de-duplicate on the message id. Combined, that gives each
 * event exactly-once <em>effect</em> without a distributed transaction.
 *
 * <p>At larger scale the poller would be replaced by change-data-capture (Debezium
 * tailing the write-ahead log); the table and the consumer contract stay the same.
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    /** Arbitrary constant identifying "the outbox relay" in PostgreSQL's advisory-lock space. */
    private static final long RELAY_LOCK_KEY = 7_324_001L;
    private static final long SEND_TIMEOUT_SECONDS = 10;
    private static final int MAX_BATCHES_PER_TICK = 20;

    private final OutboxRepository repository;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate transaction;
    private final AppMetrics metrics;
    private final Clock clock;
    private final int batchSize;
    private final Duration retention;

    public OutboxRelay(OutboxRepository repository, KafkaTemplate<String, String> kafka,
            TransactionTemplate transaction, AppMetrics metrics, MeterRegistry registry, Clock clock,
            AppProperties properties) {
        this.repository = repository;
        this.kafka = kafka;
        this.transaction = transaction;
        this.metrics = metrics;
        this.clock = clock;
        this.batchSize = properties.outbox().batchSize();
        this.retention = properties.outbox().retention();
        // The one number that says whether downstream consumers are falling behind.
        Gauge.builder("seatsurge.outbox.pending", repository, OutboxRepository::countUnpublished)
                .description("Domain events written but not yet published to Kafka")
                .register(registry);
    }

    @Scheduled(fixedDelayString = "${app.outbox.poll-interval:500ms}")
    public void relay() {
        try {
            int batches = 0;
            while (publishBatch() == batchSize && ++batches < MAX_BATCHES_PER_TICK) {
                // keep draining while full batches come back
            }
        } catch (RuntimeException e) {
            // Nothing was marked published, so the same events are retried on the next tick.
            log.warn("Outbox relay failed; will retry", e);
        }
    }

    /** @return the number of events published, 0 if there was nothing to do or another instance holds the lock */
    public int publishBatch() {
        Integer published = transaction.execute(status -> {
            if (!repository.tryAcquireRelayLock(RELAY_LOCK_KEY)) {
                return 0;
            }
            List<OutboxEvent> batch = repository.findUnpublished(batchSize);
            if (batch.isEmpty()) {
                return 0;
            }
            // Keyed by aggregate id: all events of one order land on one partition, in order.
            List<CompletableFuture<?>> sends = batch.stream()
                    .<CompletableFuture<?>>map(event -> kafka.send(Topics.ORDERS, event.aggregateId(), event.payload()))
                    .toList();
            awaitAll(sends);
            repository.markPublished(batch.stream().map(OutboxEvent::id).toList(), clock.instant());
            return batch.size();
        });
        int count = published == null ? 0 : published;
        if (count > 0) {
            metrics.outboxPublished(count);
        }
        return count;
    }

    /** Published rows are kept for a while for debugging and replay, then pruned. */
    @Scheduled(cron = "0 17 * * * *")
    public void purge() {
        int deleted = repository.deletePublishedBefore(clock.instant().minus(retention));
        if (deleted > 0) {
            log.info("Purged {} published outbox events", deleted);
        }
    }

    private static void awaitAll(List<CompletableFuture<?>> sends) {
        try {
            CompletableFuture.allOf(sends.toArray(CompletableFuture[]::new))
                    .get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while publishing outbox events", e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("Kafka did not acknowledge outbox events", e);
        }
    }
}
