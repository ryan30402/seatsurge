import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { api } from '../api/endpoints';
import type { EventSummary } from '../api/types';
import { Notice } from '../components/Notice';
import { Ticket } from '../components/Ticket';
import { useNow } from '../hooks/useCountdown';
import { formatDay, formatDayAndTime, formatTime } from '../lib/format';
import { describeError } from '../lib/messages';

export function EventsPage() {
  const events = useQuery({ queryKey: ['events'], queryFn: () => api.events() });
  const now = useNow(30_000);

  return (
    <>
      <header className="page-head">
        <h1 className="display">On sale now</h1>
        <p className="lede">
          The seat map updates live while you choose. Once you hold seats, you have five minutes to pay before
          they go back on sale.
        </p>
      </header>

      {events.isPending && <p className="quiet">Loading events…</p>}
      {events.isError && <Notice tone="error">{describeError(events.error)}</Notice>}
      {events.data?.items.length === 0 && (
        <Notice tone="info">
          Nothing is on sale yet. Sign in as an organizer to put the first event up.
        </Notice>
      )}

      <ul className="ticket-list">
        {events.data?.items.map((event) => (
          <li key={event.id}>
            <EventTicket event={event} now={now} />
          </li>
        ))}
      </ul>
    </>
  );
}

function EventTicket({ event, now }: { event: EventSummary; now: number }) {
  const salesOpen = new Date(event.salesStartAt).getTime() <= now;

  return (
    <Ticket
      stub={
        salesOpen ? (
          <>
            <p className="ticket__stub-note">{event.waitingRoomEnabled ? 'High demand: you will join a line' : 'Seats available now'}</p>
            <Link className="button button--primary" to={`/events/${event.id}`}>
              Choose seats
            </Link>
          </>
        ) : (
          <>
            <p className="ticket__stub-note">Sales open {formatDayAndTime(event.salesStartAt)}</p>
            <Link className="button" to={`/events/${event.id}`}>
              See the seat map
            </Link>
          </>
        )
      }
    >
      <h2 className="ticket__title">{event.title}</h2>
      <p className="ticket__where">{event.venue}</p>
      <p className="ticket__when">
        <time dateTime={event.startsAt}>
          {formatDay(event.startsAt)}, doors {formatTime(event.startsAt)}
        </time>
      </p>
    </Ticket>
  );
}
