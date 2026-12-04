import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link, useParams } from 'react-router-dom';
import { api } from '../api/endpoints';
import type { Order } from '../api/types';
import { Countdown } from '../components/Countdown';
import { Notice } from '../components/Notice';
import { Ticket } from '../components/Ticket';
import { formatDayAndTime, formatMoney, pluralize } from '../lib/format';
import { describeError } from '../lib/messages';

export function CheckoutPage() {
  const { orderId = '' } = useParams();
  const queryClient = useQueryClient();

  const order = useQuery({
    queryKey: ['order', orderId],
    queryFn: () => api.order(orderId),
    // While the order is unpaid, keep checking with the server: it is the server, not this
    // page's clock, that decides when a hold has run out. Poll gently while time remains,
    // once right after the deadline, then every few seconds until the order is settled.
    refetchInterval: (query) => {
      const latest = query.state.data;
      if (latest?.status !== 'PENDING') return false;
      const untilDeadline = new Date(latest.expiresAt).getTime() - Date.now();
      return untilDeadline <= 0 ? 3_000 : Math.min(15_000, untilDeadline + 1_000);
    },
  });

  const event = useQuery({
    queryKey: ['event', order.data?.eventId],
    queryFn: () => api.event(order.data!.eventId),
    enabled: order.data !== undefined,
  });

  const refreshOrder = () => {
    void queryClient.invalidateQueries({ queryKey: ['order', orderId], exact: true });
    void queryClient.invalidateQueries({ queryKey: ['orders'] });
  };

  const pay = useMutation({
    mutationFn: async (outcome: 'SUCCESS' | 'FAILURE') => {
      const payment = await api.startPayment(orderId);
      return api.simulatePayment(payment.id, outcome);
    },
    onSettled: refreshOrder,
  });
  const cancel = useMutation({ mutationFn: () => api.cancelOrder(orderId), onSettled: refreshOrder });

  if (order.isPending) return <p className="quiet">Loading your order…</p>;
  if (order.isError) {
    return (
      <>
        <Notice tone="error">{describeError(order.error)}</Notice>
        <Link to="/orders">Back to my orders</Link>
      </>
    );
  }

  const current = order.data;
  const busy = pay.isPending || cancel.isPending;
  const eventTitle = event.data?.title ?? 'Your event';

  return (
    <div className="checkout">
      <header className="page-head">
        <h1 className="display">{headline(current)}</h1>
        <p className="lede">{explanation(current)}</p>
      </header>

      {current.status === 'PENDING' && (
        <Countdown deadline={current.expiresAt} label="left to pay before the seats are released" />
      )}

      <Ticket
        tone={current.status === 'CONFIRMED' ? 'confirmed' : current.status === 'PENDING' ? 'default' : 'void'}
        stub={
          <>
            <p className="ticket__stub-note">{pluralize(current.items.length, 'ticket')}</p>
            <p className="ticket__price">{formatMoney(current.totalCents)}</p>
          </>
        }
      >
        <h2 className="ticket__title">{eventTitle}</h2>
        {event.data && (
          <>
            <p className="ticket__where">{event.data.venue}</p>
            <p className="ticket__when">{formatDayAndTime(event.data.startsAt)}</p>
          </>
        )}
        <ul className="ticket__seats">
          {current.items.map((item) => (
            <li key={item.seatId}>
              {item.section}, row {item.row}, seat {item.number}
              <span>{formatMoney(item.priceCents)}</span>
            </li>
          ))}
        </ul>
      </Ticket>

      {pay.isError && <Notice tone="error">{describeError(pay.error)}</Notice>}
      {cancel.isError && <Notice tone="error">{describeError(cancel.error)}</Notice>}
      {pay.data?.result === 'FAILED' && current.status === 'PENDING' && (
        <Notice tone="error">The card was declined. Your seats are still held, so you can try again.</Notice>
      )}
      {pay.data?.result === 'REFUND_PENDING' && (
        <Notice tone="error">
          The payment arrived after the hold ran out, so the seats were already released. It will be refunded.
        </Notice>
      )}

      {current.status === 'PENDING' && (
        <section className="pay">
          <p className="quiet">
            This project uses a test payment provider. No card is charged; the buttons report a result back to
            the server the same way a real provider would.
          </p>
          <div className="pay__actions">
            <button
              type="button"
              className="button button--primary"
              disabled={busy}
              onClick={() => pay.mutate('SUCCESS')}
            >
              {pay.isPending ? 'Paying…' : `Pay ${formatMoney(current.totalCents)}`}
            </button>
            <button type="button" className="button" disabled={busy} onClick={() => pay.mutate('FAILURE')}>
              Try a declined card
            </button>
            <button type="button" className="button button--quiet" disabled={busy} onClick={() => cancel.mutate()}>
              {cancel.isPending ? 'Cancelling…' : 'Cancel order'}
            </button>
          </div>
        </section>
      )}

      {current.status !== 'PENDING' && (
        <p className="checkout__next">
          {current.status === 'CONFIRMED' ? (
            <Link className="button" to="/orders">
              See all my orders
            </Link>
          ) : (
            <Link className="button button--primary" to={`/events/${current.eventId}`}>
              Choose seats again
            </Link>
          )}
        </p>
      )}
    </div>
  );
}

function headline(order: Order): string {
  switch (order.status) {
    case 'PENDING':
      return 'Your seats are on hold';
    case 'CONFIRMED':
      return 'You are going';
    case 'CANCELLED':
      return 'Order cancelled';
    case 'EXPIRED':
      return 'The hold ran out';
  }
}

function explanation(order: Order): string {
  switch (order.status) {
    case 'PENDING':
      return 'Nobody else can take them while the clock is running. Pay to keep them.';
    case 'CONFIRMED':
      return 'Payment received. These seats are yours.';
    case 'CANCELLED':
      return 'The seats went back on sale. Nothing was charged.';
    case 'EXPIRED':
      return 'The seats were not paid for in time, so they went back on sale. Nothing was charged.';
  }
}
