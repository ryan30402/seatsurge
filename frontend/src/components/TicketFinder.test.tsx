import { fireEvent, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import type { ComponentProps } from 'react';
import { describe, expect, it, vi } from 'vitest';
import type { Seat } from '../api/types';
import { arrangeListings, buildListings, priceSteps } from '../lib/listings';
import { groupSeats } from '../lib/seatMap';
import { seat } from '../test/fixtures';
import { TicketFinder } from './TicketFinder';

/** `rows` rows of four seats on the floor at $90, and one balcony row at $40. */
function venue(rows = 1): Seat[] {
  const seats: Seat[] = [];
  let id = 1;
  for (let r = 0; r < rows; r += 1) {
    for (let number = 1; number <= 4; number += 1) {
      seats.push(seat({ id: id++, section: 'Floor', row: String.fromCharCode(65 + r), number, priceCents: 9000 }));
    }
  }
  for (let number = 1; number <= 4; number += 1) {
    seats.push(seat({ id: id++, section: 'Balcony', row: 'A', number, priceCents: 4000 }));
  }
  return seats;
}

function renderFinder(overrides: Partial<ComponentProps<typeof TicketFinder>> = {}, rows = 1) {
  const sections = groupSeats(venue(rows));
  const handlers = {
    onQuantity: vi.fn(),
    onSort: vi.fn(),
    onMaxPrice: vi.fn(),
    onSelect: vi.fn(),
    onPreview: vi.fn(),
  };
  render(
    <TicketFinder
      listings={arrangeListings(buildListings(sections, 2), 'price', null)}
      quantity={2}
      maxQuantity={4}
      sort="price"
      priceSteps={priceSteps(sections)}
      maxPriceCents={null}
      selectedKey={null}
      {...handlers}
      {...overrides}
    />,
  );
  return handlers;
}

const listingNames = () => screen.getAllByRole('button', { name: /, row / }).map((b) => b.getAttribute('aria-label'));

describe('TicketFinder', () => {
  it('lists each row with its seats and price, in the order it was given', () => {
    renderFinder();
    expect(listingNames()).toEqual(['Balcony, row A, seats 2–3, $40 each', 'Floor, row A, seats 2–3, $90 each']);
  });

  it('reports the listing that was chosen', async () => {
    const { onSelect } = renderFinder();
    await userEvent.click(screen.getByRole('button', { name: /Balcony, row A/ }));
    expect(onSelect).toHaveBeenCalledWith(expect.objectContaining({ key: 'Balcony/A' }));
  });

  it('marks the chosen listing', () => {
    renderFinder({ selectedKey: 'Floor/A' });
    expect(screen.getByRole('button', { name: /Floor, row A/ })).toHaveAttribute('aria-pressed', 'true');
    expect(screen.getByRole('button', { name: /Balcony, row A/ })).toHaveAttribute('aria-pressed', 'false');
  });

  it('changes the party size within the order limit', async () => {
    const { onQuantity } = renderFinder();
    await userEvent.click(screen.getByRole('button', { name: 'One ticket more' }));
    expect(onQuantity).toHaveBeenCalledWith(3);
  });

  it('stops at one ticket and at the order limit', () => {
    renderFinder({ quantity: 1, maxQuantity: 1 });
    expect(screen.getByRole('button', { name: 'One ticket fewer' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'One ticket more' })).toBeDisabled();
  });

  it('turns a slider position into a price limit', () => {
    const { onMaxPrice } = renderFinder();
    fireEvent.change(screen.getByRole('slider', { name: /Price limit/ }), { target: { value: '0' } });
    expect(onMaxPrice).toHaveBeenLastCalledWith(4000);
  });

  it('treats the last slider stop as no limit', () => {
    const { onMaxPrice } = renderFinder({ maxPriceCents: 4000 });
    fireEvent.change(screen.getByRole('slider', { name: /Price limit/ }), { target: { value: '1' } });
    expect(onMaxPrice).toHaveBeenLastCalledWith(null);
  });

  it('explains what to try when no row fits', () => {
    renderFinder({ listings: [], maxPriceCents: 4000 });
    expect(screen.getByText(/No row has 2 seats together at this price/)).toBeInTheDocument();
  });

  it('shows listings but does not let them be chosen while buying is closed', () => {
    renderFinder({ disabled: true });
    expect(screen.getByRole('button', { name: /Balcony, row A/ })).toBeDisabled();
  });

  it('reveals long lists a page at a time', async () => {
    renderFinder({}, 9);
    expect(listingNames()).toHaveLength(8);

    await userEvent.click(screen.getByRole('button', { name: 'Show 2 more of 2' }));
    expect(listingNames()).toHaveLength(10);
  });
});
