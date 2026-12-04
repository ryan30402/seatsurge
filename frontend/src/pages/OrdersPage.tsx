import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { api } from '../api/endpoints';
import type { Order, OrderStatus } from '../api/types';
import { Notice } from '../components/Notice';
import { Ticket } from '../components/Ticket';
import { useCountdown } from '../hooks/useCountdown';
import { formatClock, formatDayAndTime, formatMoney, pluralize } from '../lib/format';
import { describeError } from '../lib/messages';

const STATUS_WORDS: Record<OrderStatus, string> = {
  PENDING: 'On hold',
  CONFIRMED: 'Paid',
  CANCELLED: 'Cancelled',
  EXPIRED: 'Hold ran out',
};

export function OrdersPage() {
  const orders = useQuery({ queryKey: ['orders'], queryFn: () => api.orders() });
  const notifications = useQuery({
    queryKey: ['notifications'],
    queryFn: () => api.notifications(),
    // Messages are produced asynchronously by a background consumer, so they can trail the order by a moment.
    refetchInterval: 10_000,
  });

  return (
    <>
      <header className="page-head">
        <h1 className="display">My orders</h1>
      </header>

      {orders.isPending && <p className="quiet">Loading your orders…</p>}
      {orders.isError && <Notice tone="error">{describeError(orders.error)}</Notice>}
      {orders.data?.items.length === 0 && (
        <Notice tone="info">
          You have no orders yet. <Link to="/">Find an event</Link>
        </Notice>
      )}

      <ul className="ticket-list">
        {orders.data?.items.map((order) => (
          <li key={order.id}>
            <OrderTicket order={order} />
          </li>
        ))}
      </ul>

      {notifications.data && notifications.data.length > 0 && (
        <section className="messages">
          <h2>Messages</h2>
          <ul>
            {notifications.data.map((note) => (
              <li key={note.id}>
                <time dateTime={note.createdAt}>{formatDayAndTime(note.createdAt)}</time>
                <p>{note.message}</p>
              </li>
            ))}
          </ul>
        </section>
      )}
    </>
  );
}

function OrderTicket({ order }: { order: Order }) {
  const event = useQuery({ queryKey: ['event', order.eventId], queryFn: () => api.event(order.eventId) });
  const pending = order.status === 'PENDING';
  const secondsLeft = useCountdown(pending ? order.expiresAt : null);

  return (
    <Ticket
      tone={order.status === 'CONFIRMED' ? 'confirmed' : pending ? 'default' : 'void'}
      stub={
        <>
          <p className="ticket__stub-note">
            {STATUS_WORDS[order.status]}
            {pending && `, ${formatClock(secondsLeft)} left`}
          </p>
          <p className="ticket__price">{formatMoney(order.totalCents)}</p>
          <Link className={pending ? 'button button--primary' : 'button'} to={`/orders/${order.id}`}>
            {pending ? 'Finish paying' : 'View order'}
          </Link>
        </>
      }
    >
      <h2 className="ticket__title">{event.data?.title ?? 'Loading…'}</h2>
      {event.data && <p className="ticket__where">{event.data.venue}</p>}
      <p className="ticket__when">
        {pluralize(order.items.length, 'ticket')}, ordered {formatDayAndTime(order.createdAt)}
      </p>
    </Ticket>
  );
}
