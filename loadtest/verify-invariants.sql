-- Run after a load test (or at any time, against any environment): every row must
-- report zero violations. Each query looks for a state the system must never be in.
--
--   docker compose exec -T postgres psql -U seatsurge -d seatsurge < loadtest/verify-invariants.sql

\set ON_ERROR_STOP on

WITH checks (invariant, violations) AS (

    SELECT 'a seat is sold in more than one confirmed order',
           (SELECT count(*)
              FROM (SELECT i.seat_id
                      FROM order_items i
                      JOIN orders o ON o.id = i.order_id
                     WHERE o.status = 'CONFIRMED'
                     GROUP BY i.seat_id
                    HAVING count(*) > 1) dup)

    UNION ALL
    SELECT 'a sold seat is not owned by a confirmed order',
           (SELECT count(*)
              FROM seats s
              LEFT JOIN orders o ON o.id = s.order_id
             WHERE s.status = 'SOLD' AND o.status IS DISTINCT FROM 'CONFIRMED')

    UNION ALL
    SELECT 'a held seat is not owned by a pending order',
           (SELECT count(*)
              FROM seats s
              LEFT JOIN orders o ON o.id = s.order_id
             WHERE s.status = 'HELD' AND o.status IS DISTINCT FROM 'PENDING')

    UNION ALL
    SELECT 'a confirmed order is missing one of its seats',
           (SELECT count(*)
              FROM order_items i
              JOIN orders o ON o.id = i.order_id
              JOIN seats s ON s.id = i.seat_id
             WHERE o.status = 'CONFIRMED' AND (s.status <> 'SOLD' OR s.order_id <> o.id))

    UNION ALL
    SELECT 'a cancelled or expired order still owns seats',
           (SELECT count(*)
              FROM seats s
              JOIN orders o ON o.id = s.order_id
             WHERE o.status IN ('CANCELLED', 'EXPIRED'))

    UNION ALL
    SELECT 'a buyer has two unpaid orders for the same event',
           (SELECT count(*)
              FROM (SELECT user_id, event_id
                      FROM orders
                     WHERE status = 'PENDING'
                     GROUP BY user_id, event_id
                    HAVING count(*) > 1) dup)

    UNION ALL
    SELECT 'an order total differs from the sum of its items',
           (SELECT count(*)
              FROM orders o
             WHERE o.total_cents <> (SELECT coalesce(sum(i.price_cents), 0)
                                       FROM order_items i
                                      WHERE i.order_id = o.id))

    UNION ALL
    SELECT 'an order state change has no outbox event',
           (SELECT count(*)
              FROM orders o
             WHERE o.status <> 'PENDING'
               AND NOT EXISTS (SELECT 1
                                 FROM outbox_events e
                                WHERE e.aggregate_id = o.id::text
                                  AND e.event_type = 'Order' || initcap(lower(o.status::text))))

    UNION ALL
    SELECT 'one payment confirmed more than once',
           (SELECT count(*)
              FROM (SELECT aggregate_id
                      FROM outbox_events
                     WHERE event_type = 'OrderConfirmed'
                     GROUP BY aggregate_id
                    HAVING count(*) > 1) dup)
)
SELECT invariant,
       violations,
       CASE WHEN violations = 0 THEN 'ok' ELSE 'VIOLATED' END AS result
  FROM checks;

SELECT CASE
           WHEN EXISTS (SELECT 1 FROM seats WHERE status = 'SOLD')
               THEN (SELECT count(*) FROM seats WHERE status = 'SOLD') || ' seats sold, '
                    || (SELECT count(*) FROM orders WHERE status = 'CONFIRMED') || ' confirmed orders'
           ELSE 'no sales recorded yet'
       END AS summary;
