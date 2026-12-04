import { describe, expect, it } from 'vitest';
import { row, seat } from '../test/fixtures';
import { applySeatUpdate, countByStatus, groupSeats, reconcileSelection, selectionTotal, toggleSeat } from './seatMap';

describe('groupSeats', () => {
  it('groups by section and row, keeping venue order', () => {
    const sections = groupSeats([
      seat({ id: 4, section: 'Balcony', row: 'A', number: 1, priceCents: 4000 }),
      seat({ id: 2, section: 'Floor', row: 'A', number: 2 }),
      seat({ id: 1, section: 'Floor', row: 'A', number: 1 }),
      seat({ id: 3, section: 'Floor', row: 'B', number: 1, status: 'SOLD' }),
    ]);

    expect(sections.map((s) => s.name)).toEqual(['Floor', 'Balcony']);
    expect(sections[0]?.rows.map((r) => r.label)).toEqual(['A', 'B']);
    expect(sections[0]?.rows[0]?.seats.map((s) => s.number)).toEqual([1, 2]);
    expect(sections[0]?.availableCount).toBe(2);
    expect(sections[1]?.priceCents).toBe(4000);
  });

  it('returns nothing for an empty map', () => {
    expect(groupSeats([])).toEqual([]);
  });
});

describe('toggleSeat', () => {
  const [first, second, third] = row('AVAILABLE', 'AVAILABLE', 'AVAILABLE') as [
    ReturnType<typeof seat>,
    ReturnType<typeof seat>,
    ReturnType<typeof seat>,
  ];

  it('adds an available seat', () => {
    expect(toggleSeat([], first, 4)).toEqual({ kind: 'changed', selected: [1] });
  });

  it('removes a seat that is already picked', () => {
    expect(toggleSeat([1, 2], first, 4)).toEqual({ kind: 'changed', selected: [2] });
  });

  it('refuses to go past the per-order limit', () => {
    expect(toggleSeat([1, 2], third, 2)).toEqual({ kind: 'limit', selected: [1, 2] });
  });

  it('still lets a seat be removed when the limit is reached', () => {
    expect(toggleSeat([1, 2], second, 2)).toEqual({ kind: 'changed', selected: [1] });
  });

  it.each(['HELD', 'SOLD'] as const)('refuses a %s seat', (status) => {
    expect(toggleSeat([], seat({ id: 9, status }), 4)).toEqual({ kind: 'unavailable', selected: [] });
  });
});

describe('applySeatUpdate', () => {
  it('changes only the seats named in the update', () => {
    const seats = row('AVAILABLE', 'AVAILABLE', 'AVAILABLE');

    const next = applySeatUpdate(seats, { eventId: 'e', seatIds: [2, 3], status: 'HELD' });

    expect(next.map((s) => s.status)).toEqual(['AVAILABLE', 'HELD', 'HELD']);
    expect(seats.map((s) => s.status)).toEqual(['AVAILABLE', 'AVAILABLE', 'AVAILABLE']);
  });

  it('returns the same array when nothing changes, so React can skip the re-render', () => {
    const seats = row('SOLD', 'AVAILABLE');

    expect(applySeatUpdate(seats, { eventId: 'e', seatIds: [1], status: 'SOLD' })).toBe(seats);
    expect(applySeatUpdate(seats, { eventId: 'e', seatIds: [99], status: 'HELD' })).toBe(seats);
  });
});

describe('reconcileSelection', () => {
  it('keeps picks that are still available and reports the ones someone else took', () => {
    const seats = row('AVAILABLE', 'HELD', 'SOLD', 'AVAILABLE');

    const { kept, lost } = reconcileSelection([1, 2, 3], seats);

    expect(kept).toEqual([1]);
    expect(lost.map((s) => s.id)).toEqual([2, 3]);
  });

  it('silently drops picks that are not on the map at all', () => {
    expect(reconcileSelection([42], row('AVAILABLE'))).toEqual({ kept: [], lost: [] });
  });
});

describe('totals', () => {
  it('sums the prices of the picked seats only', () => {
    const seats = [seat({ id: 1, priceCents: 8500 }), seat({ id: 2, priceCents: 5500 }), seat({ id: 3, priceCents: 100 })];

    expect(selectionTotal([1, 2], seats)).toBe(14000);
    expect(selectionTotal([], seats)).toBe(0);
  });

  it('counts seats by status', () => {
    expect(countByStatus(row('AVAILABLE', 'HELD', 'SOLD', 'SOLD'))).toEqual({ AVAILABLE: 1, HELD: 1, SOLD: 2 });
  });
});
