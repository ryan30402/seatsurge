package com.seatsurge.payment;

import java.util.Map;
import java.util.UUID;

import com.seatsurge.auth.AuthenticatedUser;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class PaymentController {

    public record PaymentResponse(UUID id, UUID orderId, PaymentStatus status, int amountCents) {
        static PaymentResponse of(Payment payment) {
            return new PaymentResponse(payment.id(), payment.orderId(), payment.status(), payment.amountCents());
        }
    }

    private final PaymentService paymentService;

    public PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    @PostMapping("/orders/{orderId}/payments")
    @ResponseStatus(HttpStatus.CREATED)
    public PaymentResponse initiate(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID orderId) {
        return PaymentResponse.of(paymentService.initiate(AuthenticatedUser.from(jwt).id(), orderId));
    }

    /**
     * Called by the payment provider, not by browsers. The body is bound as a raw string
     * because the signature covers the exact bytes that were sent; parsing and
     * re-serialising the JSON first would change them.
     *
     * <p>Always answers 2xx once the signature checks out, including for duplicates:
     * a non-2xx tells the provider to retry, and there is nothing a retry would fix.
     */
    @PostMapping("/webhooks/payments")
    public Map<String, Object> webhook(@RequestHeader(WebhookSignature.HEADER) String signature,
            @RequestBody String rawBody) {
        PaymentService.WebhookOutcome outcome = paymentService.handleWebhook(rawBody, signature);
        return Map.of("received", true, "outcome", outcome.name());
    }
}
