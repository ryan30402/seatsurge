import type { Seat, SeatUpdate } from '../api/types';

// Pure functions over seat data. Everything the seat picker decides lives here, with
// no React and no network, so the rules can be tested exhaustively.

export interface SeatRow {
  label: string;
  seats: Seat[];
}

export interface SeatSection {
  name: string;
  priceCents: number;
  availableCount: number;
  rows: SeatRow[];
}

/** Turns the flat list from the API into sections of rows, in venue order (front row first). */
export function groupSeats(seats: Seat[]): SeatSection[] {
  const sections = new Map<string, Map<string, Seat[]>>();
  for (const seat of [...seats].sort((a, b) => a.id - b.id)) {
    const rows = sections.get(seat.section) ?? new Map<string, Seat[]>();
    sections.set(seat.section, rows);
    const row = rows.get(seat.row) ?? [];
    rows.set(seat.row, row);
    row.push(seat);
  }
  return [...sections.entries()].map(([name, rows]) => {
    const all = [...rows.values()].flat();
    return {
      name,
      priceCents: Math.min(...all.map((seat) => seat.priceCents)),
      availableCount: all.filter((seat) => seat.status === 'AVAILABLE').length,
      rows: [...rows.entries()].map(([label, rowSeats]) => ({
        label,
        seats: rowSeats.sort((a, b) => a.number - b.number),
      })),
    };
  });
}

export type ToggleResult =
  | { kind: 'changed'; selected: number[] }
  | { kind: 'limit'; selected: number[] }
  | { kind: 'unavailable'; selected: number[] };

/** Adds or removes a seat from the selection, enforcing availability and the per-order limit. */
export function toggleSeat(selected: number[], seat: Seat, maxSeats: number): ToggleResult {
  if (selected.includes(seat.id)) {
    return { kind: 'changed', selected: selected.filter((id) => id !== seat.id) };
  }
  if (seat.status !== 'AVAILABLE') {
    return { kind: 'unavailable', selected };
  }
  if (selected.length >= maxSeats) {
    return { kind: 'limit', selected };
  }
  return { kind: 'changed', selected: [...selected, seat.id] };
}

/** Applies a live update to the seat list. Returns the same array if nothing changed. */
export function applySeatUpdate(seats: Seat[], update: SeatUpdate): Seat[] {
  const changed = new Set(update.seatIds);
  let touched = false;
  const next = seats.map((seat) => {
    if (!changed.has(seat.id) || seat.status === update.status) return seat;
    touched = true;
    return { ...seat, status: update.status };
  });
  return touched ? next : seats;
}

/**
 * Splits a selection into seats that can still be bought and seats someone else took
 * while the buyer was deciding.
 */
export function reconcileSelection(selected: number[], seats: Seat[]): { kept: number[]; lost: Seat[] } {
  const byId = new Map(seats.map((seat) => [seat.id, seat]));
  const kept: number[] = [];
  const lost: Seat[] = [];
  for (const id of selected) {
    const seat = byId.get(id);
    if (seat && seat.status === 'AVAILABLE') kept.push(id);
    else if (seat) lost.push(seat);
  }
  return { kept, lost };
}

export function selectionTotal(selected: number[], seats: Seat[]): number {
  const chosen = new Set(selected);
  return seats.filter((seat) => chosen.has(seat.id)).reduce((sum, seat) => sum + seat.priceCents, 0);
}

export function countByStatus(seats: Seat[]): Record<Seat['status'], number> {
  const counts = { AVAILABLE: 0, HELD: 0, SOLD: 0 };
  for (const seat of seats) counts[seat.status] += 1;
  return counts;
}
