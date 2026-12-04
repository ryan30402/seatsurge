import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { ApiError } from '../api/client';
import { api } from '../api/endpoints';
import type { CreateEventInput, EventSummary, SectionInput } from '../api/types';
import { Field } from '../components/Field';
import { Notice } from '../components/Notice';
import { formatDayAndTime, formatMoney } from '../lib/format';
import { describeError } from '../lib/messages';

interface SectionDraft {
  name: string;
  rows: string;
  seatsPerRow: string;
  price: string;
}

const FIRST_SECTION: SectionDraft = { name: 'Floor', rows: '6', seatsPerRow: '12', price: '85' };

export function OrganizerPage() {
  const queryClient = useQueryClient();
  const events = useQuery({ queryKey: ['owned-events'], queryFn: () => api.ownedEvents() });

  const [title, setTitle] = useState('');
  const [venue, setVenue] = useState('');
  const [startsAt, setStartsAt] = useState('');
  const [salesStartAt, setSalesStartAt] = useState('');
  const [waitingRoom, setWaitingRoom] = useState(false);
  const [maxTickets, setMaxTickets] = useState('4');
  const [sections, setSections] = useState<SectionDraft[]>([FIRST_SECTION]);

  const create = useMutation({
    mutationFn: (input: CreateEventInput) => api.createEvent(input),
    onSuccess: () => {
      setTitle('');
      setVenue('');
      setSections([FIRST_SECTION]);
      void queryClient.invalidateQueries({ queryKey: ['owned-events'] });
    },
  });
  const fieldErrors = create.error instanceof ApiError ? create.error.fieldErrors : {};

  function handleSubmit(event: FormEvent) {
    event.preventDefault();
    create.mutate({
      title,
      venue,
      description: '',
      // datetime-local has no time zone; new Date() reads it as local time and toISOString converts to UTC.
      // The field is required, so the browser will not submit the form while it is empty.
      startsAt: new Date(startsAt).toISOString(),
      salesStartAt: salesStartAt ? new Date(salesStartAt).toISOString() : new Date().toISOString(),
      waitingRoomEnabled: waitingRoom,
      maxTicketsPerOrder: Number(maxTickets),
      sections: sections.map(toSectionInput),
    });
  }

  function updateSection(index: number, patch: Partial<SectionDraft>) {
    setSections((current) => current.map((section, i) => (i === index ? { ...section, ...patch } : section)));
  }

  const totalSeats = sections.reduce((sum, s) => sum + (Number(s.rows) || 0) * (Number(s.seatsPerRow) || 0), 0);

  return (
    <>
      <header className="page-head">
        <h1 className="display">Organizer</h1>
        <p className="lede">Create an event as a draft, check it, then publish it to put it on sale.</p>
      </header>

      <section className="panel">
        <h2>Your events</h2>
        {events.isPending && <p className="quiet">Loading…</p>}
        {events.isError && <Notice tone="error">{describeError(events.error)}</Notice>}
        {events.data?.items.length === 0 && <p className="quiet">No events yet. Create the first one below.</p>}
        <ul className="owned">
          {events.data?.items.map((event) => (
            <OwnedEvent key={event.id} event={event} />
          ))}
        </ul>
      </section>

      <section className="panel">
        <h2>New event</h2>
        <form className="form form--wide" onSubmit={handleSubmit}>
          <Field label="Title" error={fieldErrors.title}>
            <input value={title} onChange={(e) => setTitle(e.target.value)} required />
          </Field>
          <Field label="Venue" error={fieldErrors.venue}>
            <input value={venue} onChange={(e) => setVenue(e.target.value)} required />
          </Field>
          <div className="form__row">
            <Field label="Show starts" error={fieldErrors.startsAt}>
              <input type="datetime-local" value={startsAt} onChange={(e) => setStartsAt(e.target.value)} required />
            </Field>
            <Field label="Sales open" help="Leave empty to open sales as soon as you publish.">
              <input type="datetime-local" value={salesStartAt} onChange={(e) => setSalesStartAt(e.target.value)} />
            </Field>
            <Field label="Most tickets per order" error={fieldErrors.maxTicketsPerOrder}>
              <input
                type="number"
                min={1}
                max={10}
                value={maxTickets}
                onChange={(e) => setMaxTickets(e.target.value)}
              />
            </Field>
          </div>

          <fieldset className="sections">
            <legend>Seating sections</legend>
            {sections.map((section, index) => (
              <div className="form__row" key={index}>
                <Field label="Section name">
                  <input value={section.name} onChange={(e) => updateSection(index, { name: e.target.value })} />
                </Field>
                <Field label="Rows">
                  <input
                    type="number"
                    min={1}
                    value={section.rows}
                    onChange={(e) => updateSection(index, { rows: e.target.value })}
                  />
                </Field>
                <Field label="Seats per row">
                  <input
                    type="number"
                    min={1}
                    value={section.seatsPerRow}
                    onChange={(e) => updateSection(index, { seatsPerRow: e.target.value })}
                  />
                </Field>
                <Field label="Price in dollars">
                  <input
                    type="number"
                    min={0}
                    step="0.01"
                    value={section.price}
                    onChange={(e) => updateSection(index, { price: e.target.value })}
                  />
                </Field>
                {sections.length > 1 && (
                  <button
                    type="button"
                    className="button button--quiet"
                    onClick={() => setSections((current) => current.filter((_, i) => i !== index))}
                  >
                    Remove section
                  </button>
                )}
              </div>
            ))}
            <button
              type="button"
              className="button"
              onClick={() =>
                setSections((current) => [...current, { name: '', rows: '4', seatsPerRow: '10', price: '50' }])
              }
            >
              Add a section
            </button>
            <p className="quiet">{totalSeats.toLocaleString('en-US')} seats in total.</p>
          </fieldset>

          <label className="check">
            <input type="checkbox" checked={waitingRoom} onChange={(e) => setWaitingRoom(e.target.checked)} />
            <span>
              Use a waiting room
              <small>For high-demand shows: buyers line up and are let in a few at a time.</small>
            </span>
          </label>

          {create.isError && <Notice tone="error">{describeError(create.error)}</Notice>}
          {create.isSuccess && <Notice tone="success">Draft created. Publish it above when you are ready.</Notice>}

          <button className="button button--primary" type="submit" disabled={create.isPending}>
            {create.isPending ? 'Creating…' : 'Create draft'}
          </button>
        </form>
      </section>
    </>
  );
}

function OwnedEvent({ event }: { event: EventSummary }) {
  const queryClient = useQueryClient();
  const stats = useQuery({
    queryKey: ['event-stats', event.id],
    queryFn: () => api.eventStats(event.id),
    refetchInterval: 5_000,
  });
  const publish = useMutation({
    mutationFn: () => api.publishEvent(event.id),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['owned-events'] });
      void queryClient.invalidateQueries({ queryKey: ['events'] });
    },
  });

  return (
    <li className="owned__item">
      <div>
        <h3>{event.title}</h3>
        <p className="quiet">
          {event.venue}, {formatDayAndTime(event.startsAt)}
        </p>
        {stats.data && (
          <dl className="stats">
            <div>
              <dt>Available</dt>
              <dd>{stats.data.available}</dd>
            </div>
            <div>
              <dt>On hold</dt>
              <dd>{stats.data.held}</dd>
            </div>
            <div>
              <dt>Sold</dt>
              <dd>{stats.data.sold}</dd>
            </div>
            <div>
              <dt>Revenue</dt>
              <dd>{formatMoney(stats.data.revenueCents)}</dd>
            </div>
          </dl>
        )}
        {publish.isError && <Notice tone="error">{describeError(publish.error)}</Notice>}
      </div>
      {event.status === 'DRAFT' ? (
        <button type="button" className="button button--primary" disabled={publish.isPending} onClick={() => publish.mutate()}>
          {publish.isPending ? 'Publishing…' : 'Publish'}
        </button>
      ) : (
        <Link className="button" to={`/events/${event.id}`}>
          Open event page
        </Link>
      )}
    </li>
  );
}

function toSectionInput(draft: SectionDraft): SectionInput {
  return {
    name: draft.name.trim(),
    rows: Number(draft.rows),
    seatsPerRow: Number(draft.seatsPerRow),
    priceCents: Math.round(Number(draft.price) * 100),
  };
}
