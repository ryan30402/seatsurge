import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { Link, useLocation, useNavigate, useParams } from 'react-router-dom';
import { ApiError, newIdempotencyKey } from '../api/client';
import { api } from '../api/endpoints';
import type { QueueStatus, Seat, SeatMap as SeatMapData } from '../api/types';
import { useAuth } from '../auth/AuthContext';
import { Notice } from '../components/Notice';
import { SeatLegend, SeatMap } from '../components/SeatMap';
import { TicketFinder } from '../components/TicketFinder';
import { useNow } from '../hooks/useCountdown';
import { useSeatStream, type StreamState } from '../hooks/useSeatStream';
import { formatDayAndTime, formatMoney, pluralize, seatLabel } from '../lib/format';
import {
  arrangeListings,
  buildListings,
  matchingListing,
  priceSteps,
  type Listing,
  type ListingSort,
} from '../lib/listings';
import { describeError, isDefiniteAnswer } from '../lib/messages';
import {
  applySeatUpdate,
  countByStatus,
  groupSeats,
  reconcileSelection,
  selectionTotal,
  toggleSeat,
} from '../lib/seatMap';

const NO_SEATS: Seat[] = [];
const NO_IDS: number[] = [];

export function EventPage() {
  const { eventId = '' } = useParams();
  const { user } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const queryClient = useQueryClient();
  const now = useNow(15_000);

  const event = useQuery({ queryKey: ['event', eventId], queryFn: () => api.event(eventId) });
  const seatMap = useQuery({
    queryKey: ['seats', eventId],
    queryFn: ({ signal }) => api.seatMap(eventId, signal),
    // Live updates do the real work; this periodic refetch repairs anything a dropped update left stale.
    refetchInterval: 20_000,
  });

  const stream = useSeatStream(eventId, {
    onUpdate: (update) =>
      queryClient.setQueryData<SeatMapData>(
        ['seats', eventId],
        (current) => current && { ...current, seats: applySeatUpdate(current.seats, update) },
      ),
    onOpen: () => void queryClient.invalidateQueries({ queryKey: ['seats', eventId] }),
  });

  const [picked, setPicked] = useState<number[]>([]);
  const [hint, setHint] = useState<string | null>(null);
  // What the ticket finder is asked for: party size, ordering and a price limit.
  const [quantity, setQuantity] = useState(2);
  const [sort, setSort] = useState<ListingSort>('price');
  const [maxPrice, setMaxPrice] = useState<number | null>(null);
  const [previewIds, setPreviewIds] = useState<number[]>(NO_IDS);
  // One key per purchase attempt; see the hold mutation for when it is replaced.
  const [attemptKey, setAttemptKey] = useState(() => newIdempotencyKey());

  const seats = seatMap.data?.seats ?? NO_SEATS;
  const sections = useMemo(() => groupSeats(seats), [seats]);
  // Derived on every render from live data, so a seat someone else takes drops out of
  // the cart without any effect or extra state to keep in sync.
  const { kept, lost } = useMemo(() => reconcileSelection(picked, seats), [picked, seats]);

  const maxSeats = event.data?.maxTicketsPerOrder ?? 1;
  const party = Math.min(quantity, maxSeats);
  // Listings are derived from the same live seat data as the map, so a row disappears
  // from the list the moment its last block of neighbouring seats is taken.
  const steps = useMemo(() => priceSteps(sections), [sections]);
  const listings = useMemo(
    () => arrangeListings(buildListings(sections, party), sort, maxPrice),
    [sections, party, sort, maxPrice],
  );
  const selectedListing = useMemo(() => matchingListing(listings, kept), [listings, kept]);

  const needsLine = event.data?.waitingRoomEnabled === true;
  const queueKey = ['queue', eventId, user?.id ?? null];
  const queue = useQuery({
    queryKey: queueKey,
    queryFn: () => api.queueStatus(eventId),
    enabled: needsLine && user !== null,
    refetchInterval: (query) => {
      const state = query.state.data?.state;
      if (state === 'WAITING') return 2_000;
      return state === 'ADMITTED' ? 15_000 : false;
    },
  });
  const join = useMutation({
    mutationFn: () => api.joinQueue(eventId),
    onSuccess: (status) => queryClient.setQueryData(queueKey, status),
  });

  const hold = useMutation({
    mutationFn: () => api.holdSeats(eventId, kept, attemptKey),
    onSuccess: (order) => {
      queryClient.setQueryData(['order', order.id], order);
      void queryClient.invalidateQueries({ queryKey: ['orders'] });
      navigate(`/orders/${order.id}`);
    },
    onError: (error) => {
      // A definite "no" ends this attempt, so the next click starts a new one. If the
      // request may never have arrived (network error, 5xx), the key is kept: retrying
      // with it cannot reserve the seats twice.
      if (isDefiniteAnswer(error)) setAttemptKey(newIdempotencyKey());
      void queryClient.invalidateQueries({ queryKey: ['seats', eventId] });
      void queryClient.invalidateQueries({ queryKey: ['queue', eventId] });
    },
  });

  if (event.isPending) return <p className="quiet">Loading event…</p>;
  if (event.isError) {
    return (
      <>
        <Notice tone="error">{describeError(event.error)}</Notice>
        <Link to="/">Back to all events</Link>
      </>
    );
  }

  const details = event.data;
  const salesStart = new Date(details.salesStartAt).getTime();
  const showStart = new Date(details.startsAt).getTime();
  const salesOpen = details.status === 'ON_SALE' && salesStart <= now && now < showStart;
  const admitted = !needsLine || queue.data?.state === 'ADMITTED';
  const canPick = salesOpen && admitted;
  const seatsLeft = countByStatus(seats).AVAILABLE;
  const lowestPrice = steps[0];

  function changeSelection(next: number[], nextHint: string | null) {
    setPicked(next);
    // A different set of seats is a different purchase attempt.
    setAttemptKey(newIdempotencyKey());
    setHint(nextHint);
    hold.reset();
  }

  function handleToggle(seat: Seat) {
    const result = toggleSeat(kept, seat, maxSeats);
    changeSelection(result.selected, result.kind === 'limit' ? `You can buy up to ${maxSeats} seats in one order.` : null);
  }

  function handleListing(listing: Listing) {
    changeSelection(
      listing.seats.map((seat) => seat.id),
      null,
    );
    setPreviewIds(NO_IDS);
  }

  const keptSeats = seats.filter((seat) => kept.includes(seat.id));
  const holdFailedOnExistingOrder = hold.error instanceof ApiError && hold.error.code === 'PENDING_ORDER_EXISTS';

  return (
    <>
      <header className="page-head">
        <h1 className="display">{details.title}</h1>
        <p className="lede">
          {details.venue}
          <br />
          <time dateTime={details.startsAt}>{formatDayAndTime(details.startsAt)}</time>
        </p>
      </header>

      {seatMap.data && (
        <ul className="facts" aria-label="Ticket availability">
          {lowestPrice !== undefined && (
            <li>
              <strong>{formatMoney(lowestPrice)}</strong>
              <span>lowest price</span>
            </li>
          )}
          <li>
            <strong>{seatsLeft}</strong>
            <span>
              of {seats.length} {seats.length === 1 ? 'seat' : 'seats'} left
            </span>
          </li>
          <li>
            <strong>{maxSeats}</strong>
            <span>tickets per order at most</span>
          </li>
        </ul>
      )}

      {!salesOpen && (
        <Notice tone="info">
          {now < salesStart
            ? `Sales open ${formatDayAndTime(details.salesStartAt)}. Until then you can look around the map.`
            : 'Sales for this event are closed.'}
        </Notice>
      )}
      {salesOpen && needsLine && (
        <WaitingRoom
          signedIn={user !== null}
          status={queue.data}
          joining={join.isPending}
          onJoin={() => join.mutate()}
          returnTo={location.pathname}
        />
      )}

      <div className="picker">
        <div className="picker__map">
          <div className="picker__bar">
            <SeatLegend />
            <LiveBadge state={stream} />
          </div>
          {seatMap.isPending && <p className="quiet">Loading the seat map…</p>}
          {seatMap.isError && <Notice tone="error">{describeError(seatMap.error)}</Notice>}
          <SeatMap
            sections={sections}
            selectedIds={kept}
            onToggle={handleToggle}
            readOnly={!canPick}
            previewIds={previewIds}
            maxPriceCents={maxPrice}
          />
        </div>

        <div className="picker__side" data-picked={kept.length > 0 ? '' : undefined}>
          {seatMap.data && (
            <TicketFinder
              listings={listings}
              quantity={party}
              maxQuantity={maxSeats}
              onQuantity={setQuantity}
              sort={sort}
              onSort={setSort}
              priceSteps={steps}
              maxPriceCents={maxPrice}
              onMaxPrice={setMaxPrice}
              selectedKey={selectedListing?.key ?? null}
              onSelect={handleListing}
              onPreview={(listing) => setPreviewIds(listing ? listing.seats.map((seat) => seat.id) : NO_IDS)}
              disabled={!canPick}
            />
          )}

          <aside className="cart" aria-label="Your seats">
            <h2 className="cart__title">Your seats</h2>
            {keptSeats.length === 0 ? (
              <p className="quiet">
                {canPick
                  ? `Choose a row from the list, or pick up to ${maxSeats} seats on the map.`
                  : 'You can pick seats once sales are open and it is your turn.'}
              </p>
            ) : (
              <ul className="cart__list">
                {keptSeats.map((seat) => (
                  <li key={seat.id}>
                    <span>{seatLabel(seat)}</span>
                    <span className="cart__price">{formatMoney(seat.priceCents)}</span>
                    <button
                      type="button"
                      className="cart__remove"
                      aria-label={`Remove ${seatLabel(seat)}`}
                      onClick={() => handleToggle(seat)}
                    >
                      Remove
                    </button>
                  </li>
                ))}
              </ul>
            )}
            {keptSeats.length > 0 && (
              <button type="button" className="cart__reset" onClick={() => changeSelection([], null)}>
                Choose different seats
              </button>
            )}

            {lost.length > 0 && (
              <Notice tone="error">
                {lost.map(seatLabel).join('; ')} {lost.length === 1 ? 'was' : 'were'} just taken by someone else.
              </Notice>
            )}
            {hint && <Notice tone="info">{hint}</Notice>}
            {hold.isError && (
              <Notice tone="error">
                {describeError(hold.error)} {holdFailedOnExistingOrder && <Link to="/orders">Open my orders</Link>}
              </Notice>
            )}

            <p className="cart__total">
              <span>Total</span>
              <strong>{formatMoney(selectionTotal(kept, seats))}</strong>
            </p>
            {user ? (
              <button
                type="button"
                className="button button--primary button--block"
                disabled={kept.length === 0 || !canPick || hold.isPending}
                onClick={() => hold.mutate()}
              >
                {hold.isPending ? 'Holding…' : kept.length === 0 ? 'Hold seats' : `Hold ${pluralize(kept.length, 'seat')}`}
              </button>
            ) : (
              <Link className="button button--primary button--block" to="/sign-in" state={{ from: location.pathname }}>
                Sign in to hold seats
              </Link>
            )}
            <p className="quiet small">Holding keeps the seats yours for five minutes while you pay.</p>
          </aside>
        </div>
      </div>
    </>
  );
}

interface WaitingRoomProps {
  signedIn: boolean;
  status: QueueStatus | undefined;
  joining: boolean;
  onJoin: () => void;
  returnTo: string;
}

function WaitingRoom({ signedIn, status, joining, onJoin, returnTo }: WaitingRoomProps) {
  if (!signedIn) {
    return (
      <Notice tone="info">
        This show is in high demand, so buyers are let in a few at a time.{' '}
        <Link to="/sign-in" state={{ from: returnTo }}>
          Sign in to join the line
        </Link>
      </Notice>
    );
  }
  if (!status || status.state === 'NOT_REQUIRED') return null;

  if (status.state === 'ADMITTED') {
    const minutes = Math.max(1, Math.ceil(status.admittedSecondsLeft / 60));
    return (
      <Notice tone="success">
        It is your turn. You have about {pluralize(minutes, 'minute')} to hold your seats.
      </Notice>
    );
  }

  if (status.state === 'WAITING') {
    return (
      <section className="line" aria-live="polite">
        <p className="line__position">{status.position}</p>
        <div>
          <h2 className="line__title">
            {status.position === 1 ? 'You are next in line' : 'Your place in line'}
          </h2>
          <p className="quiet">Keep this page open. It updates by itself and lets you in when it is your turn.</p>
        </div>
      </section>
    );
  }

  return (
    <section className="line">
      <div>
        <h2 className="line__title">This show is in high demand</h2>
        <p className="quiet">Buyers are let in a few at a time, in the order they joined the line.</p>
      </div>
      <button type="button" className="button button--primary" disabled={joining} onClick={onJoin}>
        {joining ? 'Joining…' : 'Join the line'}
      </button>
    </section>
  );
}

function LiveBadge({ state }: { state: StreamState }) {
  const text =
    state === 'live'
      ? 'Live availability'
      : state === 'reconnecting'
        ? 'Reconnecting. Availability may be out of date.'
        : 'Connecting…';
  return (
    <p className="live" data-state={state} role="status">
      <span className="live__dot" aria-hidden="true" />
      {text}
    </p>
  );
}
