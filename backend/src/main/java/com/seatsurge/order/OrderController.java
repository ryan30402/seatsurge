package com.seatsurge.order;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.seatsurge.auth.AuthenticatedUser;
import com.seatsurge.common.ApiException;
import com.seatsurge.common.PageResponse;
import com.seatsurge.order.OrderService.OrderDetails;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class OrderController {

    private static final int MAX_PAGE_SIZE = 50;

    public record HoldRequest(@NotEmpty @Size(max = 10) List<@NotNull Long> seatIds) {
    }

    public record ItemResponse(long seatId, String section, String row, int number, int priceCents) {
    }

    public record OrderResponse(
            UUID id,
            UUID eventId,
            OrderStatus status,
            int totalCents,
            Instant expiresAt,
            Instant createdAt,
            Instant confirmedAt,
            List<ItemResponse> items) {

        public static OrderResponse of(OrderDetails details) {
            Order order = details.order();
            List<ItemResponse> items = details.items().stream()
                    .map(item -> new ItemResponse(item.seatId(), item.section(), item.rowLabel(), item.seatNumber(),
                            item.priceCents()))
                    .toList();
            return new OrderResponse(order.id(), order.eventId(), order.status(), order.totalCents(),
                    order.expiresAt(), order.createdAt(), order.confirmedAt(), items);
        }
    }

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    /**
     * Reserve seats. The {@code Idempotency-Key} header is mandatory: the client generates
     * one per purchase attempt and re-sends it on retry, which makes a double click or a
     * timed-out request safe to repeat.
     */
    @PostMapping("/events/{eventId}/holds")
    @ResponseStatus(HttpStatus.CREATED)
    public OrderResponse hold(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID eventId,
            @RequestHeader("Idempotency-Key") String idempotencyKey, @Valid @RequestBody HoldRequest request) {
        if (!idempotencyKey.matches("[A-Za-z0-9_-]{8,80}")) {
            throw ApiException.badRequest("INVALID_IDEMPOTENCY_KEY",
                    "Idempotency-Key must be 8-80 characters of letters, digits, '-' or '_'");
        }
        UUID userId = AuthenticatedUser.from(jwt).id();
        return OrderResponse.of(orderService.placeHold(userId, eventId, request.seatIds(), idempotencyKey));
    }

    @GetMapping("/orders")
    public PageResponse<OrderResponse> list(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        UUID userId = AuthenticatedUser.from(jwt).id();
        int safePage = Math.max(0, page);
        int safeSize = Math.clamp(size, 1, MAX_PAGE_SIZE);
        List<OrderResponse> items = orderService.list(userId, safePage, safeSize).stream()
                .map(OrderResponse::of)
                .toList();
        return new PageResponse<>(items, safePage, safeSize, orderService.count(userId));
    }

    @GetMapping("/orders/{orderId}")
    public OrderResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID orderId) {
        return OrderResponse.of(orderService.get(AuthenticatedUser.from(jwt).id(), orderId));
    }

    @PostMapping("/orders/{orderId}/cancel")
    public OrderResponse cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID orderId) {
        return OrderResponse.of(orderService.cancel(AuthenticatedUser.from(jwt).id(), orderId));
    }
}
