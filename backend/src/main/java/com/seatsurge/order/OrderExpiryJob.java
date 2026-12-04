package com.seatsurge.order;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The reaper: periodically returns abandoned carts to sale.
 *
 * <p>Runs on every instance with no leader election. Coordination happens in the
 * database instead ({@code FOR UPDATE SKIP LOCKED}), so adding instances makes expiry
 * faster rather than racy.
 */
@Component
public class OrderExpiryJob {

    private static final Logger log = LoggerFactory.getLogger(OrderExpiryJob.class);

    private final OrderService orderService;

    public OrderExpiryJob(OrderService orderService) {
        this.orderService = orderService;
    }

    @Scheduled(fixedDelayString = "${app.expiry.interval:5s}")
    public void run() {
        try {
            orderService.expireDueOrders();
        } catch (RuntimeException e) {
            // Never let one bad run kill the schedule; the next tick picks the same orders up again.
            log.error("Order expiry run failed", e);
        }
    }
}
