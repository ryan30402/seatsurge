import type { Seat, SeatStatus } from '../api/types';

let nextId = 1;

/** Builds a seat with sensible defaults; tests override only what they are about. */
export function seat(overrides: Partial<Seat> = {}): Seat {
  const id = overrides.id ?? nextId++;
  return { id, section: 'Floor', row: 'A', number: id, priceCents: 5000, status: 'AVAILABLE', ...overrides };
}

/** A single row of seats numbered from 1, with the given statuses in order. */
export function row(...statuses: SeatStatus[]): Seat[] {
  return statuses.map((status, index) => seat({ id: index + 1, number: index + 1, status }));
}
