package com.seatsurge.payment;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import com.seatsurge.auth.AuthenticatedUser;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.databind.json.JsonMapper;

/**
 * Stands in for a real payment provider so the whole purchase flow runs locally.
 *
 * <p>It does exactly what a provider does: build an event, sign it with the shared
 * secret, and deliver it to the webhook handler. The handler cannot tell the
 * difference, so signature verification, de-duplication and the late-payment path
 * are all exercised for real. Disabled outside development with
 * {@code app.payment.mock-gateway-enabled=false}; swapping in a real provider means
 * deleting this class and pointing the provider at {@code /api/v1/webhooks/payments}.
 */
@RestController
@RequestMapping("/api/v1/mock-gateway")
@ConditionalOnProperty(prefix = "app.payment", name = "mock-gateway-enabled", havingValue = "true")
public class MockGatewayController {

    public enum Outcome {
        SUCCESS,
        FAILURE
    }

    public record SimulateRequest(@NotNull Outcome outcome) {
    }

    public record SimulateResponse(String providerEventId, PaymentService.WebhookOutcome result) {
    }

    private final PaymentService paymentService;
    private final WebhookSignature signature;
    private final JsonMapper json;
    private final Clock clock;

    public MockGatewayController(PaymentService paymentService, WebhookSignature signature, JsonMapper json,
            Clock clock) {
        this.paymentService = paymentService;
        this.signature = signature;
        this.json = json;
        this.clock = clock;
    }

    @PostMapping("/payments/{paymentId}/simulate")
    public SimulateResponse simulate(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID paymentId,
            @Valid @RequestBody SimulateRequest request) {
        paymentService.getOwned(AuthenticatedUser.from(jwt).id(), paymentId);

        Instant now = clock.instant();
        String providerEventId = "evt_" + UUID.randomUUID();
        String type = request.outcome() == Outcome.SUCCESS
                ? WebhookPayload.TYPE_SUCCEEDED
                : WebhookPayload.TYPE_FAILED;
        String body = json.writeValueAsString(new WebhookPayload(providerEventId, type, paymentId, now));

        return new SimulateResponse(providerEventId, paymentService.handleWebhook(body, signature.sign(body, now)));
    }
}
