package com.seatsurge.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.seatsurge.support.IntegrationTest;

import org.junit.jupiter.api.Test;

/** The happy path and its nearest neighbours, driven through the HTTP API like a browser would. */
class PurchaseFlowTest extends IntegrationTest {

    @Test
    void buyerReservesPaysAndDownstreamConsumersCatchUpThroughKafka() throws Exception {
        UUID eventId = newEventOnSale(2, 5, false);
        List<Long> seats = seatIds(eventId).subList(0, 2);
        Account buyer = newBuyer();

        // Browsing needs no account.
        mvc.perform(get("/api/v1/events/{eventId}", eventId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ON_SALE"));
        mvc.perform(get("/api/v1/events/{eventId}/seats", eventId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.seats.length()").value(10));

        UUID orderId = hold(buyer, eventId, seats);
        assertThat(orderStatus(orderId)).isEqualTo("PENDING");
        assertThat(seats).allSatisfy(seat -> assertThat(seatStatus(seat)).isEqualTo("HELD"));

        UUID paymentId = startPayment(buyer, orderId);
        assertThat(simulatePayment(buyer, paymentId, "SUCCESS")).isEqualTo("CONFIRMED");

        mvc.perform(get("/api/v1/orders/{orderId}", orderId).header("Authorization", buyer.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.totalCents").value(10000))
                .andExpect(jsonPath("$.items.length()").value(2));
        assertThat(seats).allSatisfy(seat -> assertThat(seatStatus(seat)).isEqualTo("SOLD"));

        // Sold seats stay sold.
        Account rival = newBuyer();
        mvc.perform(holdRequest(rival, eventId, newKey(), seats))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SEAT_UNAVAILABLE"));

        // Asynchronous half: outbox row -> relay -> Kafka -> two independent consumer groups.
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            String notifications = getJson("/api/v1/me/notifications", buyer);
            List<Object> confirmations = JsonPath.read(notifications, "$[?(@.kind == 'OrderConfirmed')]");
            assertThat(confirmations).hasSize(1);

            int ticketsSold = jdbc.sql("SELECT tickets_sold FROM event_sales_stats WHERE event_id = :eventId")
                    .param("eventId", eventId)
                    .query(Integer.class)
                    .optional()
                    .orElse(0);
            assertThat(ticketsSold).isEqualTo(2);
        });
    }

    @Test
    void aFailedChargeLeavesTheOrderOpenForAnotherAttempt() throws Exception {
        UUID eventId = newEventOnSale(1, 2, false);
        Account buyer = newBuyer();
        UUID orderId = hold(buyer, eventId, seatIds(eventId));

        UUID firstPayment = startPayment(buyer, orderId);
        assertThat(simulatePayment(buyer, firstPayment, "FAILURE")).isEqualTo("FAILED");
        assertThat(orderStatus(orderId)).isEqualTo("PENDING");

        UUID secondPayment = startPayment(buyer, orderId);
        assertThat(secondPayment).isNotEqualTo(firstPayment);
        assertThat(simulatePayment(buyer, secondPayment, "SUCCESS")).isEqualTo("CONFIRMED");
        assertThat(orderStatus(orderId)).isEqualTo("CONFIRMED");
    }

    @Test
    void startingPaymentTwiceReturnsTheSamePayment() throws Exception {
        UUID eventId = newEventOnSale(1, 1, false);
        Account buyer = newBuyer();
        UUID orderId = hold(buyer, eventId, seatIds(eventId));

        assertThat(startPayment(buyer, orderId)).isEqualTo(startPayment(buyer, orderId));
    }

    @Test
    void cancellingPutsTheSeatsBackOnSaleImmediately() throws Exception {
        UUID eventId = newEventOnSale(1, 2, false);
        List<Long> seats = seatIds(eventId);
        Account buyer = newBuyer();
        UUID orderId = hold(buyer, eventId, seats);

        mvc.perform(post("/api/v1/orders/{orderId}/cancel", orderId).header("Authorization", buyer.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        assertThat(seats).allSatisfy(seat -> assertThat(seatStatus(seat)).isEqualTo("AVAILABLE"));

        // The Redis marker was released too, otherwise this would be rejected before reaching the database.
        hold(newBuyer(), eventId, seats);
    }

    @Test
    void oneBuyerCannotSeeOrCancelAnothersOrder() throws Exception {
        UUID eventId = newEventOnSale(1, 1, false);
        UUID orderId = hold(newBuyer(), eventId, seatIds(eventId));
        Account stranger = newBuyer();

        mvc.perform(get("/api/v1/orders/{orderId}", orderId).header("Authorization", stranger.bearer()))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/orders/{orderId}/cancel", orderId).header("Authorization", stranger.bearer()))
                .andExpect(status().isNotFound());
        assertThat(orderStatus(orderId)).isEqualTo("PENDING");
    }

    @Test
    void rejectsMoreSeatsThanTheEventAllowsPerOrder() throws Exception {
        UUID eventId = newEventOnSale(1, 6, false);

        mvc.perform(holdRequest(newBuyer(), eventId, newKey(), seatIds(eventId).subList(0, 5)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_SEAT_COUNT"));
    }
}
