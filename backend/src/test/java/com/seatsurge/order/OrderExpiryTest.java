package com.seatsurge.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.seatsurge.support.IntegrationTest;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** What happens when the five-minute hold runs out, including the awkward races around it. */
class OrderExpiryTest extends IntegrationTest {

    private static final Duration PAST_THE_HOLD = Duration.ofMinutes(6);

    @Autowired
    private OrderService orderService;

    @Test
    void anUnpaidOrderExpiresAndItsSeatsGoBackOnSale() throws Exception {
        UUID eventId = newEventOnSale(1, 2, false);
        List<Long> seats = seatIds(eventId);
        UUID orderId = hold(newBuyer(), eventId, seats);

        // Not due yet: a reaper run must leave it alone. (The run's return value is not asserted
        // anywhere in this class, because orders left behind by other tests may be due as well.)
        orderService.expireDueOrders();
        assertThat(orderStatus(orderId)).isEqualTo("PENDING");

        clock.advance(PAST_THE_HOLD);
        orderService.expireDueOrders();

        assertThat(orderStatus(orderId)).isEqualTo("EXPIRED");
        assertThat(seats).allSatisfy(seat -> assertThat(seatStatus(seat)).isEqualTo("AVAILABLE"));
        hold(newBuyer(), eventId, seats);
    }

    @Test
    void paymentCannotBeStartedOnceTheHoldHasRunOut() throws Exception {
        UUID eventId = newEventOnSale(1, 1, false);
        Account buyer = newBuyer();
        UUID orderId = hold(buyer, eventId, seatIds(eventId));

        clock.advance(PAST_THE_HOLD);

        mvc.perform(post("/api/v1/orders/{orderId}/payments", orderId).header("Authorization", buyer.bearer()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_PAYABLE"));
    }

    /**
     * The buyer pays at 4:59, the provider confirms at 5:01, and the reaper has not run
     * yet. The seats are still held for this order, so the buyer keeps them.
     */
    @Test
    void aPaymentThatLandsJustAfterTheDeadlineStillWinsIfTheSeatsWereNotReleased() throws Exception {
        UUID eventId = newEventOnSale(1, 1, false);
        Account buyer = newBuyer();
        UUID orderId = hold(buyer, eventId, seatIds(eventId));
        UUID paymentId = startPayment(buyer, orderId);

        clock.advance(PAST_THE_HOLD);

        assertThat(simulatePayment(buyer, paymentId, "SUCCESS")).isEqualTo("CONFIRMED");
        assertThat(orderStatus(orderId)).isEqualTo("CONFIRMED");
        // A confirmed order is never reaped, however late the reaper shows up.
        orderService.expireDueOrders();
        assertThat(orderStatus(orderId)).isEqualTo("CONFIRMED");
    }

    /**
     * Same timing, but the reaper got there first and the seats may already belong to
     * someone else. The charge cannot be honoured, so it is flagged for refund instead
     * of silently double-selling or silently keeping the money.
     */
    @Test
    void aPaymentThatLandsAfterTheSeatsWereReleasedIsFlaggedForRefund() throws Exception {
        UUID eventId = newEventOnSale(1, 1, false);
        long seat = seatIds(eventId).getFirst();
        Account buyer = newBuyer();
        UUID orderId = hold(buyer, eventId, List.of(seat));
        UUID paymentId = startPayment(buyer, orderId);

        clock.advance(PAST_THE_HOLD);
        orderService.expireDueOrders();

        assertThat(simulatePayment(buyer, paymentId, "SUCCESS")).isEqualTo("REFUND_PENDING");
        assertThat(orderStatus(orderId)).isEqualTo("EXPIRED");
        assertThat(seatStatus(seat)).isEqualTo("AVAILABLE");
        assertThat(paymentStatus(paymentId)).isEqualTo("REFUND_PENDING");
    }

    private String paymentStatus(UUID paymentId) {
        return jdbc.sql("SELECT status FROM payments WHERE id = :id").param("id", paymentId)
                .query(String.class).single();
    }
}
