import { describe, expect, it } from 'vitest';
import type { Seat } from '../api/types';
import { row, seat } from '../test/fixtures';
import {
  arrangeListings,
  availableRuns,
  bestBlock,
  buildListings,
  matchingListing,
  priceSteps,
  seatRange,
} from './listings';
import { groupSeats } from './seatMap';

const numbers = (seats: Seat[] | undefined) => seats?.map((s) => s.number);

/** Floor A: two seats together. Floor B: one seat left. Balcony A: three cheaper seats. */
function venue(): Seat[] {
  return [
    seat({ id: 1, section: 'Floor', row: 'A', number: 1 }),
    seat({ id: 2, section: 'Floor', row: 'A', number: 2 }),
    seat({ id: 3, section: 'Floor', row: 'B', number: 1, status: 'SOLD' }),
    seat({ id: 4, section: 'Floor', row: 'B', number: 2 }),
    seat({ id: 5, section: 'Balcony', row: 'A', number: 1, priceCents: 4000 }),
    seat({ id: 6, section: 'Balcony', row: 'A', number: 2, priceCents: 4000 }),
    seat({ id: 7, section: 'Balcony', row: 'A', number: 3, priceCents: 4000 }),
  ];
}

describe('availableRuns', () => {
  it('breaks a row wherever a seat is taken', () => {
    const runs = availableRuns(
      row('AVAILABLE', 'AVAILABLE', 'SOLD', 'AVAILABLE', 'HELD', 'AVAILABLE', 'AVAILABLE', 'AVAILABLE'),
    );
    expect(runs.map(numbers)).toEqual([[1, 2], [4], [6, 7, 8]]);
  });

  it('treats a gap in the numbering as an aisle', () => {
    const runs = availableRuns([1, 2, 4, 5].map((number) => seat({ id: number, number })));
    expect(runs.map(numbers)).toEqual([
      [1, 2],
      [4, 5],
    ]);
  });
});

describe('bestBlock', () => {
  const all = (count: number) => row(...Array.from({ length: count }, () => 'AVAILABLE' as const));

  it('picks the block nearest the middle of the row', () => {
    const block = bestBlock(all(8), 2);
    expect(numbers(block?.seats)).toEqual([4, 5]);
    expect(block?.offCentre).toBe(0);
  });

  it('keeps the lower seat numbers when two blocks are equally central', () => {
    expect(numbers(bestBlock(all(5), 2)?.seats)).toEqual([2, 3]);
  });

  it('never seats a party across a taken seat', () => {
    const seats = row('AVAILABLE', 'AVAILABLE', 'SOLD', 'AVAILABLE', 'AVAILABLE', 'AVAILABLE');
    expect(numbers(bestBlock(seats, 3)?.seats)).toEqual([4, 5, 6]);
    expect(bestBlock(seats, 4)).toBeNull();
  });
});

describe('buildListings', () => {
  it('offers one listing for each row that can seat the party together', () => {
    const listings = buildListings(groupSeats(venue()), 2);

    expect(listings.map((l) => l.key)).toEqual(['Floor/A', 'Balcony/A']);
    // Floor B is skipped but still counts as a row closer to the stage than the balcony.
    expect(listings.map((l) => l.rowRank)).toEqual([0, 2]);
    expect(listings.map((l) => l.totalCents)).toEqual([10000, 8000]);
  });

  it('finds single seats in rows too small for a pair', () => {
    expect(buildListings(groupSeats(venue()), 1).map((l) => l.key)).toEqual(['Floor/A', 'Floor/B', 'Balcony/A']);
  });
});

describe('arrangeListings', () => {
  const listings = buildListings(groupSeats(venue()), 2);

  it('puts the cheapest total first when sorting by price', () => {
    expect(arrangeListings(listings, 'price', null).map((l) => l.key)).toEqual(['Balcony/A', 'Floor/A']);
  });

  it('puts the rows nearest the stage first when sorting by best seats', () => {
    expect(arrangeListings(listings, 'best', null).map((l) => l.key)).toEqual(['Floor/A', 'Balcony/A']);
  });

  it('drops listings above the price limit', () => {
    expect(arrangeListings(listings, 'best', 4000).map((l) => l.key)).toEqual(['Balcony/A']);
  });
});

describe('priceSteps', () => {
  it('lists the prices still on sale, cheapest first', () => {
    const soldOutBox = seat({ id: 8, section: 'Box', row: 'A', number: 1, priceCents: 9000, status: 'SOLD' });
    expect(priceSteps(groupSeats([...venue(), soldOutBox]))).toEqual([4000, 5000]);
  });
});

describe('seatRange', () => {
  it('names one seat or the ends of a block', () => {
    expect(seatRange([seat({ id: 3, number: 3 })])).toBe('Seat 3');
    expect(seatRange([3, 4, 5].map((number) => seat({ id: number, number })))).toBe('Seats 3–5');
  });
});

describe('matchingListing', () => {
  const listings = buildListings(groupSeats(venue()), 2);

  it('recognises a selection that is exactly one listing, in any order', () => {
    expect(matchingListing(listings, [2, 1])?.key).toBe('Floor/A');
  });

  it('does not match a partial or empty selection', () => {
    expect(matchingListing(listings, [1])).toBeNull();
    expect(matchingListing(listings, [])).toBeNull();
  });
});
