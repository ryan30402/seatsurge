package com.seatsurge.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.seatsurge.support.IntegrationTest;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import tools.jackson.databind.json.JsonMapper;

/** The webhook endpoint is public, so everything it accepts has to prove itself. */
class PaymentWebhookTest extends IntegrationTest {

    @Autowired
    private WebhookSignature signature;

    @Autowired
    private JsonMapper json;

    @Test
    void aForgedSignatureIsRejectedAndChangesNothing() throws Exception {
        UUID eventId = newEventOnSale(1, 1, false);
        Account buyer = newBuyer();
        UUID orderId = hold(buyer, eventId, seatIds(eventId));
        UUID paymentId = startPayment(buyer, orderId);
        String body = succeeded("evt_forged_" + UUID.randomUUID(), paymentId);

        // Someone who knows the API shape but not the secret tries to confirm their own order for free.
        deliver(body, "t=" + clock.instant().getEpochSecond() + ",v1=" + "00".repeat(32))
                .andExpect(status().isUnauthorized());

        assertThat(orderStatus(orderId)).isEqualTo("PENDING");
    }

    @Test
    void aRequestWithoutASignatureHeaderIsRejected() throws Exception {
        mvc.perform(post("/api/v1/webhooks/payments").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void aRedeliveredEventIsAcknowledgedButAppliedOnlyOnce() throws Exception {
        UUID eventId = newEventOnSale(1, 1, false);
        Account buyer = newBuyer();
        UUID orderId = hold(buyer, eventId, seatIds(eventId));
        UUID paymentId = startPayment(buyer, orderId);
        String body = succeeded("evt_" + UUID.randomUUID(), paymentId);
        String header = signature.sign(body, clock.instant());

        deliver(body, header).andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("CONFIRMED"));
        // Providers retry until they get a 2xx, and sometimes after: the same event arrives again.
        deliver(body, header).andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("DUPLICATE"));

        assertThat(orderStatus(orderId)).isEqualTo("CONFIRMED");
        long confirmations = jdbc.sql("""
                SELECT count(*) FROM outbox_events
                 WHERE aggregate_id = :orderId AND event_type = 'OrderConfirmed'
                """)
                .param("orderId", orderId.toString())
                .query(Long.class)
                .single();
        assertThat(confirmations).as("downstream consumers hear about the sale once").isEqualTo(1);
    }

    @Test
    void anEventForAnUnknownPaymentIsNotFound() throws Exception {
        String body = succeeded("evt_" + UUID.randomUUID(), UUID.randomUUID());

        deliver(body, signature.sign(body, clock.instant())).andExpect(status().isNotFound());
    }

    private String succeeded(String providerEventId, UUID paymentId) {
        return json.writeValueAsString(
                new WebhookPayload(providerEventId, WebhookPayload.TYPE_SUCCEEDED, paymentId, clock.instant()));
    }

    private ResultActions deliver(String body, String signatureHeader) throws Exception {
        return mvc.perform(post("/api/v1/webhooks/payments")
                .header(WebhookSignature.HEADER, signatureHeader)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }
}
