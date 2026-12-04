package com.seatsurge.payment;

import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

import com.seatsurge.common.ApiException;
import com.seatsurge.ops.AppMetrics;
import com.seatsurge.order.Order;
import com.seatsurge.order.OrderRepository;
import com.seatsurge.order.OrderService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.json.JsonMapper;

@Service
public class PaymentService {

    public enum WebhookOutcome {
        /** Order paid, seats sold. */
        CONFIRMED,
        /** Provider reported a failed charge; the order stays open until its hold expires. */
        FAILED,
        /** Charge succeeded but the seats were already released. */
        REFUND_PENDING,
        /** This provider event was processed before. */
        DUPLICATE,
        /** Nothing to do: unknown event type, or the payment already reached a final state. */
        IGNORED
    }

    private final PaymentRepository payments;
    private final OrderRepository orders;
    private final OrderService orderService;
    private final WebhookSignature signature;
    private final TransactionTemplate transaction;
    private final JsonMapper json;
    private final AppMetrics metrics;
    private final Clock clock;

    public PaymentService(PaymentRepository payments, OrderRepository orders, OrderService orderService,
            WebhookSignature signature, TransactionTemplate transaction, JsonMapper json, AppMetrics metrics,
            Clock clock) {
        this.payments = payments;
        this.orders = orders;
        this.orderService = orderService;
        this.signature = signature;
        this.transaction = transaction;
        this.json = json;
        this.metrics = metrics;
        this.clock = clock;
    }

    /** Starts (or resumes) paying for an order. Calling it twice returns the same payment. */
    public Payment initiate(UUID userId, UUID orderId) {
        return transaction.execute(status -> {
            Order order = orders.findByIdForUpdate(orderId)
                    .filter(found -> found.userId().equals(userId))
                    .orElseThrow(() -> ApiException.notFound("Order"));
            Instant now = clock.instant();
            if (!order.isPending() || !now.isBefore(order.expiresAt())) {
                throw ApiException.conflict("ORDER_NOT_PAYABLE", "This order can no longer be paid");
            }
            return payments.findInitiatedByOrder(orderId).orElseGet(() -> {
                Payment payment = new Payment(UUID.randomUUID(), orderId, PaymentStatus.INITIATED,
                        order.totalCents(), now, now);
                payments.insert(payment);
                return payment;
            });
        });
    }

    public Payment getOwned(UUID userId, UUID paymentId) {
        Payment payment = payments.findById(paymentId).orElseThrow(() -> ApiException.notFound("Payment"));
        orders.findById(payment.orderId())
                .filter(order -> order.userId().equals(userId))
                .orElseThrow(() -> ApiException.notFound("Payment"));
        return payment;
    }

    /**
     * Applies a provider notification. Safe against the three things that go wrong with
     * webhooks in production: forged requests, duplicate deliveries, and late arrival.
     */
    public WebhookOutcome handleWebhook(String rawBody, String signatureHeader) {
        if (!signature.isValid(rawBody, signatureHeader, clock.instant())) {
            metrics.webhook("rejected");
            throw ApiException.unauthorized("Invalid webhook signature");
        }
        WebhookPayload payload = parse(rawBody);
        WebhookOutcome outcome = transaction.execute(status -> apply(payload));
        metrics.webhook(String.valueOf(outcome).toLowerCase(Locale.ROOT));
        return outcome;
    }

    private WebhookOutcome apply(WebhookPayload payload) {
        Payment unlocked = payments.findById(payload.paymentId())
                .orElseThrow(() -> ApiException.notFound("Payment"));

        // Lock order: order row first, then payment row. Every writer uses the same order,
        // so a webhook and the expiry reaper queue up instead of deadlocking.
        Order order = orders.findByIdForUpdate(unlocked.orderId())
                .orElseThrow(() -> ApiException.notFound("Order"));
        Payment payment = payments.findByIdForUpdate(unlocked.id())
                .orElseThrow(() -> ApiException.notFound("Payment"));

        if (!payments.recordWebhookEvent(payload.id(), payment.id(), payload.type())) {
            return WebhookOutcome.DUPLICATE;
        }
        if (payment.status() != PaymentStatus.INITIATED) {
            return WebhookOutcome.IGNORED;
        }

        Instant now = clock.instant();
        switch (payload.type()) {
            case WebhookPayload.TYPE_SUCCEEDED -> {
                if (order.isPending()) {
                    // Still pending means the seats are still held for this order, even if the
                    // timer has technically run out: the reaper has not released them yet, and
                    // it cannot while we hold the row lock. The customer paid, so they get them.
                    orderService.confirmLocked(order, now);
                    payments.updateStatus(payment.id(), PaymentStatus.SUCCEEDED, now);
                    return WebhookOutcome.CONFIRMED;
                }
                // Paid too late: the seats went back on sale and may belong to someone else now.
                payments.updateStatus(payment.id(), PaymentStatus.REFUND_PENDING, now);
                orderService.requestRefundLocked(order, now);
                return WebhookOutcome.REFUND_PENDING;
            }
            case WebhookPayload.TYPE_FAILED -> {
                payments.updateStatus(payment.id(), PaymentStatus.FAILED, now);
                return WebhookOutcome.FAILED;
            }
            default -> {
                return WebhookOutcome.IGNORED;
            }
        }
    }

    private WebhookPayload parse(String rawBody) {
        WebhookPayload payload;
        try {
            payload = json.readValue(rawBody, WebhookPayload.class);
        } catch (RuntimeException e) {
            throw ApiException.badRequest("MALFORMED_WEBHOOK", "Webhook body is not valid JSON");
        }
        if (payload == null || payload.id() == null || payload.type() == null || payload.paymentId() == null) {
            throw ApiException.badRequest("MALFORMED_WEBHOOK", "Webhook body is missing required fields");
        }
        return payload;
    }
}
