import type { Seat } from '../api/types';
import type { SeatSection } from './seatMap';

// Pure functions that turn the seat map into "listings": for each row, the best block of
// neighbouring seats that fits the party. The ticket finder only renders what these return,
// so the rules for "seats together" and "best seats" can be tested without React.

export type ListingSort = 'price' | 'best';

export interface Listing {
  key: string;
  section: string;
  row: string;
  seats: Seat[];
  /** Price of the dearest seat in the block; seats in one row normally share a price. */
  priceCents: number;
  totalCents: number;
  /** Rows counted from the stage across the whole venue; 0 is the front row. */
  rowRank: number;
  /** Distance between the middle of the block and the middle of its row, in seats. */
  offCentre: number;
}

/** Splits a row (sorted by seat number) into runs of available seats that sit side by side. */
export function availableRuns(rowSeats: Seat[]): Seat[][] {
  const runs: Seat[][] = [];
  let current: Seat[] = [];
  for (const seat of rowSeats) {
    const previous = current.at(-1);
    if (seat.status !== 'AVAILABLE') {
      if (current.length > 0) runs.push(current);
      current = [];
    } else if (previous === undefined || seat.number === previous.number + 1) {
      current.push(seat);
    } else {
      // A gap in the numbering is an aisle: seats on either side are not together.
      runs.push(current);
      current = [seat];
    }
  }
  if (current.length > 0) runs.push(current);
  return runs;
}

/** The block of `quantity` neighbouring seats closest to the middle of the row, if there is one. */
export function bestBlock(rowSeats: Seat[], quantity: number): { seats: Seat[]; offCentre: number } | null {
  if (quantity < 1) return null;
  const position = new Map(rowSeats.map((seat, index) => [seat.id, index]));
  const middle = (rowSeats.length - 1) / 2;
  let best: { seats: Seat[]; offCentre: number } | null = null;
  for (const run of availableRuns(rowSeats)) {
    for (let start = 0; start + quantity <= run.length; start += 1) {
      const block = run.slice(start, start + quantity);
      const first = block[0];
      if (!first) continue;
      const offCentre = Math.abs((position.get(first.id) ?? 0) + (quantity - 1) / 2 - middle);
      // Strictly closer wins, so a tie keeps the lower seat numbers.
      if (best === null || offCentre < best.offCentre) best = { seats: block, offCentre };
    }
  }
  return best;
}

/** One listing per row that can seat the whole party together, in venue order. */
export function buildListings(sections: SeatSection[], quantity: number): Listing[] {
  const listings: Listing[] = [];
  let rowRank = 0;
  for (const section of sections) {
    for (const row of section.rows) {
      const block = bestBlock(row.seats, quantity);
      if (block) {
        const prices = block.seats.map((seat) => seat.priceCents);
        listings.push({
          key: `${section.name}/${row.label}`,
          section: section.name,
          row: row.label,
          seats: block.seats,
          priceCents: Math.max(...prices),
          totalCents: prices.reduce((sum, price) => sum + price, 0),
          rowRank,
          offCentre: block.offCentre,
        });
      }
      rowRank += 1;
    }
  }
  return listings;
}

/** Applies the price limit, then orders by total price or by closeness to the stage. */
export function arrangeListings(listings: Listing[], sort: ListingSort, maxPriceCents: number | null): Listing[] {
  const affordable =
    maxPriceCents === null ? listings : listings.filter((listing) => listing.priceCents <= maxPriceCents);
  const byPosition = (a: Listing, b: Listing) => a.rowRank - b.rowRank || a.offCentre - b.offCentre;
  const byPrice = (a: Listing, b: Listing) => a.totalCents - b.totalCents || byPosition(a, b);
  return [...affordable].sort(sort === 'best' ? byPosition : byPrice);
}

/** The distinct prices a buyer can still pay, cheapest first. Drives the price limit control. */
export function priceSteps(sections: SeatSection[]): number[] {
  const prices = new Set<number>();
  for (const section of sections) {
    for (const row of section.rows) {
      for (const seat of row.seats) {
        if (seat.status === 'AVAILABLE') prices.add(seat.priceCents);
      }
    }
  }
  return [...prices].sort((a, b) => a - b);
}

/** "Seat 5" or "Seats 5–8" for a block of neighbouring seats. */
export function seatRange(seats: Seat[]): string {
  const first = seats[0];
  const last = seats.at(-1);
  if (!first || !last) return '';
  return first.id === last.id ? `Seat ${first.number}` : `Seats ${first.number}–${last.number}`;
}

/** The listing whose seats are exactly the current selection, if the selection came from one. */
export function matchingListing(listings: Listing[], selectedIds: number[]): Listing | null {
  if (selectedIds.length === 0) return null;
  const chosen = new Set(selectedIds);
  return (
    listings.find(
      (listing) => listing.seats.length === chosen.size && listing.seats.every((seat) => chosen.has(seat.id)),
    ) ?? null
  );
}
