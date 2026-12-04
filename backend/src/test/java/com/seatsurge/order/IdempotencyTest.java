package com.seatsurge.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.jayway.jsonpath.JsonPath;
import com.seatsurge.common.ApiException;
import com.seatsurge.support.IntegrationTest;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Retries are a fact of life on mobile networks. A retried purchase must never become two purchases. */
class IdempotencyTest extends IntegrationTest {

    @Autowired
    private OrderService orderService;

    @Test
    void retryingWithTheSameKeyReturnsTheOriginalOrder() throws Exception {
        UUID eventId = newEventOnSale(1, 2, false);
        List<Long> seats = seatIds(eventId);
        Account buyer = newBuyer();
        String key = newKey();

        String first = mvc.perform(holdRequest(buyer, eventId, key, seats))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String retry = mvc.perform(holdRequest(buyer, eventId, key, seats))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();

        assertThat(JsonPath.<String>read(retry, "$.id")).isEqualTo(JsonPath.<String>read(first, "$.id"));
        assertThat(ordersWithKey(buyer, key)).isEqualTo(1);
    }

    @Test
    void concurrentDuplicatesProduceExactlyOneOrder() throws Exception {
        UUID eventId = newEventOnSale(1, 2, false);
        List<Long> seats = seatIds(eventId);
        Account buyer = newBuyer();
        String key = newKey();

        Callable<UUID> attempt = () -> {
            try {
                return orderService.placeHold(buyer.id(), eventId, seats, key).order().id();
            } catch (ApiException inFlightDuplicate) {
                // A duplicate that arrives while the original is still committing is turned
                // away with 409; it must not create a second order.
                assertThat(inFlightDuplicate.status().value()).isEqualTo(409);
                return null;
            }
        };
        List<Future<UUID>> results;
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            results = pool.invokeAll(Collections.nCopies(8, attempt));
        }

        assertThat(ordersWithKey(buyer, key)).isEqualTo(1);
        UUID orderId = orderService.placeHold(buyer.id(), eventId, seats, key).order().id();
        for (Future<UUID> result : results) {
            UUID returned = result.get();
            if (returned != null) {
                assertThat(returned).isEqualTo(orderId);
            }
        }
    }

    @Test
    void aSecondCartForTheSameEventIsRefusedWhileTheFirstIsUnpaid() throws Exception {
        UUID eventId = newEventOnSale(1, 4, false);
        List<Long> seats = seatIds(eventId);
        Account buyer = newBuyer();
        hold(buyer, eventId, seats.subList(0, 2));

        mvc.perform(holdRequest(buyer, eventId, newKey(), seats.subList(2, 4)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PENDING_ORDER_EXISTS"));

        // The refused request must not leave its seats blocked: someone else can take them.
        assertThat(seats.subList(2, 4)).allSatisfy(seat -> assertThat(seatStatus(seat)).isEqualTo("AVAILABLE"));
        hold(newBuyer(), eventId, seats.subList(2, 4));
    }

    @Test
    void reusingAKeyForADifferentEventIsAnError() throws Exception {
        UUID firstEvent = newEventOnSale(1, 1, false);
        UUID otherEvent = newEventOnSale(1, 1, false);
        Account buyer = newBuyer();
        String key = newKey();
        mvc.perform(holdRequest(buyer, firstEvent, key, seatIds(firstEvent))).andExpect(status().isCreated());

        mvc.perform(holdRequest(buyer, otherEvent, key, seatIds(otherEvent)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    void theKeyHeaderIsMandatoryAndValidated() throws Exception {
        UUID eventId = newEventOnSale(1, 1, false);

        mvc.perform(holdRequest(newBuyer(), eventId, "short", seatIds(eventId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_IDEMPOTENCY_KEY"));
    }

    private long ordersWithKey(Account buyer, String key) {
        return jdbc.sql("SELECT count(*) FROM orders WHERE user_id = :userId AND idempotency_key = :key")
                .param("userId", buyer.id())
                .param("key", key)
                .query(Long.class)
                .single();
    }
}
