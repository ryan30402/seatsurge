package com.seatsurge.order;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.stream.IntStream;

import com.seatsurge.common.ApiException;
import com.seatsurge.order.OrderService.OrderDetails;
import com.seatsurge.support.IntegrationTest;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * The reason this project exists: many buyers, one seat, exactly one winner.
 *
 * <p>These tests call the service from real threads against real PostgreSQL and Redis.
 * Each asserts an invariant that must hold for <em>every</em> interleaving, so they do
 * not depend on timing to pass.
 */
class HoldConcurrencyTest extends IntegrationTest {

    private static final int BUYERS = 40;

    @Autowired
    private OrderService orderService;

    @Autowired
    private StringRedisTemplate redis;

    @Test
    void exactlyOneOfManyConcurrentBuyersGetsTheSeat() throws Exception {
        UUID eventId = newEventOnSale(1, 1, false);
        long seat = seatIds(eventId).getFirst();

        Race race = race(buyers(BUYERS),
                buyer -> orderService.placeHold(buyer.id(), eventId, List.of(seat), newKey()));

        assertThat(race.unexpected).isEmpty();
        assertThat(race.winners).hasSize(1);
        assertThat(race.rejected).hasSize(BUYERS - 1)
                .allSatisfy(rejection -> assertThat(rejection.code()).isEqualTo("SEAT_UNAVAILABLE"));
        assertThat(seatOwner(seat)).isEqualTo(race.winners.getFirst().order().id());
    }

    /**
     * Redis is only the fast path. This test deletes its markers continuously while
     * buyers race, which is what a Redis restart or failover looks like, and checks
     * that PostgreSQL alone still lets exactly one of them through.
     */
    @Test
    void databaseAloneStillAllowsOnlyOneWinnerWhenRedisLosesItsMarkers() throws Exception {
        UUID eventId = newEventOnSale(1, 1, false);
        long seat = seatIds(eventId).getFirst();
        String marker = "seat:{" + eventId + "}:" + seat;

        AtomicBoolean racing = new AtomicBoolean(true);
        Thread saboteur = Thread.ofPlatform().start(() -> {
            while (racing.get()) {
                redis.delete(marker);
            }
        });
        Race race;
        try {
            race = race(buyers(BUYERS),
                    buyer -> orderService.placeHold(buyer.id(), eventId, List.of(seat), newKey()));
        } finally {
            racing.set(false);
            saboteur.join();
        }

        assertThat(race.unexpected).isEmpty();
        assertThat(race.winners).hasSize(1);
        assertThat(race.rejected).hasSize(BUYERS - 1);
        assertThat(heldSeatCount(eventId)).isEqualTo(1);
    }

    @Test
    void overlappingMultiSeatRequestsAreAllOrNothingAndNeverShareASeat() throws Exception {
        UUID eventId = newEventOnSale(1, 8, false);
        List<Long> seats = seatIds(eventId);
        List<Account> buyers = buyers(BUYERS);

        // Buyer i asks for three adjacent seats starting at i mod 6, so requests overlap heavily.
        Race race = race(buyers, buyer -> {
            int start = buyers.indexOf(buyer) % 6;
            return orderService.placeHold(buyer.id(), eventId, seats.subList(start, start + 3), newKey());
        });

        assertThat(race.unexpected).isEmpty();
        assertThat(race.winners).isNotEmpty();

        Set<Long> claimed = new HashSet<>();
        for (OrderDetails winner : race.winners) {
            // All or nothing: a winner holds every seat it asked for.
            assertThat(winner.items()).hasSize(3);
            for (OrderItem item : winner.items()) {
                // No sharing: a seat appears in at most one winning order.
                assertThat(claimed.add(item.seatId())).as("seat %s held twice", item.seatId()).isTrue();
                assertThat(seatOwner(item.seatId())).isEqualTo(winner.order().id());
            }
        }
        // And nothing is held that no winner accounts for (no partial holds left behind).
        assertThat(heldSeatCount(eventId)).isEqualTo(claimed.size());
    }

    // ---- harness ------------------------------------------------------------

    private static final class Race {
        final List<OrderDetails> winners = Collections.synchronizedList(new ArrayList<>());
        final List<ApiException> rejected = Collections.synchronizedList(new ArrayList<>());
        final List<Throwable> unexpected = Collections.synchronizedList(new ArrayList<>());
    }

    /** Lines every buyer up behind one latch, then releases them together. */
    private Race race(List<Account> buyers, Function<Account, OrderDetails> attempt) throws InterruptedException {
        Race race = new Race();
        CountDownLatch ready = new CountDownLatch(buyers.size());
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(buyers.size());
        try {
            for (Account buyer : buyers) {
                pool.execute(() -> {
                    ready.countDown();
                    try {
                        go.await();
                        race.winners.add(attempt.apply(buyer));
                    } catch (ApiException e) {
                        race.rejected.add(e);
                    } catch (Throwable t) {
                        race.unexpected.add(t);
                    }
                });
            }
            assertThat(ready.await(30, TimeUnit.SECONDS)).isTrue();
            go.countDown();
        } finally {
            pool.shutdown();
        }
        assertThat(pool.awaitTermination(90, TimeUnit.SECONDS)).as("race finished in time").isTrue();
        return race;
    }

    private List<Account> buyers(int count) {
        return IntStream.range(0, count).mapToObj(i -> newBuyer()).toList();
    }

    private UUID seatOwner(long seatId) {
        return jdbc.sql("SELECT order_id FROM seats WHERE id = :id").param("id", seatId).query(UUID.class).single();
    }

    private long heldSeatCount(UUID eventId) {
        return jdbc.sql("SELECT count(*) FROM seats WHERE event_id = :eventId AND status = 'HELD'")
                .param("eventId", eventId)
                .query(Long.class)
                .single();
    }
}
