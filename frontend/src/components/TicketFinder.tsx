import { useState } from 'react';
import { formatMoney, pluralize } from '../lib/format';
import { seatRange, type Listing, type ListingSort } from '../lib/listings';

const PAGE_SIZE = 8;

interface TicketFinderProps {
  /** Already filtered and sorted; the finder only presents them. */
  listings: Listing[];
  quantity: number;
  maxQuantity: number;
  onQuantity: (next: number) => void;
  sort: ListingSort;
  onSort: (next: ListingSort) => void;
  /** Distinct prices still on sale, cheapest first. */
  priceSteps: number[];
  maxPriceCents: number | null;
  onMaxPrice: (next: number | null) => void;
  selectedKey: string | null;
  onSelect: (listing: Listing) => void;
  /** Called while a listing is pointed at, so the map can show where it is. */
  onPreview: (listing: Listing | null) => void;
  /** Listings stay visible but cannot be chosen (sales closed, or not this buyer's turn yet). */
  disabled?: boolean;
}

/**
 * The quick way to buy: say how many tickets, and pick a row from a list instead of
 * hunting for neighbouring seats on the map.
 */
export function TicketFinder({
  listings,
  quantity,
  maxQuantity,
  onQuantity,
  sort,
  onSort,
  priceSteps,
  maxPriceCents,
  onMaxPrice,
  selectedKey,
  onSelect,
  onPreview,
  disabled = false,
}: TicketFinderProps) {
  const [shown, setShown] = useState(PAGE_SIZE);
  const visible = listings.slice(0, shown);
  const hidden = listings.length - visible.length;

  const lastStep = priceSteps.length - 1;
  const stepIndex = maxPriceCents === null ? lastStep : Math.max(0, priceSteps.indexOf(maxPriceCents));
  const limit = priceSteps[stepIndex];

  return (
    <section className="finder" aria-labelledby="finder-title">
      <h2 className="finder__title" id="finder-title">
        Find seats together
      </h2>

      <div className="finder__controls">
        <div className="finder__row">
          <span className="finder__label" id="finder-quantity">
            Tickets
          </span>
          <div className="stepper" role="group" aria-labelledby="finder-quantity">
            <button
              type="button"
              aria-label="One ticket fewer"
              disabled={quantity <= 1}
              onClick={() => onQuantity(quantity - 1)}
            >
              −
            </button>
            <output aria-live="polite">{quantity}</output>
            <button
              type="button"
              aria-label="One ticket more"
              disabled={quantity >= maxQuantity}
              onClick={() => onQuantity(quantity + 1)}
            >
              +
            </button>
          </div>
        </div>

        <div className="finder__row">
          <span className="finder__label" id="finder-sort">
            Show first
          </span>
          <div className="segmented" role="group" aria-labelledby="finder-sort">
            <button type="button" aria-pressed={sort === 'price'} onClick={() => onSort('price')}>
              Lowest price
            </button>
            <button type="button" aria-pressed={sort === 'best'} onClick={() => onSort('best')}>
              Best seats
            </button>
          </div>
        </div>

        {priceSteps.length > 1 && limit !== undefined && (
          <label className="finder__price">
            <span className="finder__row">
              <span className="finder__label">Price limit</span>
              {/* Not an <output>: inside a label it would become the labelled control instead of the slider. */}
              <span className="finder__value">
                {stepIndex === lastStep ? 'Any price' : `Up to ${formatMoney(limit)} each`}
              </span>
            </span>
            <input
              type="range"
              className="finder__range"
              min={0}
              max={lastStep}
              step={1}
              value={stepIndex}
              aria-valuetext={stepIndex === lastStep ? 'Any price' : `Up to ${formatMoney(limit)} each`}
              onChange={(event) => {
                const index = Number(event.target.value);
                onMaxPrice(index >= lastStep ? null : (priceSteps[index] ?? null));
              }}
            />
          </label>
        )}
      </div>

      {listings.length === 0 ? (
        <p className="finder__empty quiet">
          No row has {pluralize(quantity, 'seat')} together{maxPriceCents === null ? '' : ' at this price'}. Try fewer
          tickets{maxPriceCents === null ? '' : ' or a higher price limit'}, or pick single seats on the map.
        </p>
      ) : (
        <ul className="finder__list" aria-label={`${pluralize(listings.length, 'row')} with seats together`}>
          {visible.map((listing) => (
            <li key={listing.key}>
              <button
                type="button"
                className="listing"
                aria-pressed={listing.key === selectedKey}
                aria-label={`${listing.section}, row ${listing.row}, ${seatRange(listing.seats).toLowerCase()}, ${formatMoney(listing.priceCents)} each`}
                disabled={disabled}
                onClick={() => onSelect(listing)}
                onMouseEnter={() => onPreview(listing)}
                onMouseLeave={() => onPreview(null)}
                onFocus={() => onPreview(listing)}
                onBlur={() => onPreview(null)}
              >
                <span className="listing__place">
                  {listing.section}, row {listing.row}
                </span>
                <span className="listing__seats">{seatRange(listing.seats)}</span>
                <span className="listing__price">
                  {formatMoney(listing.priceCents)}
                  <small>each</small>
                </span>
              </button>
            </li>
          ))}
        </ul>
      )}

      {hidden > 0 && (
        <button type="button" className="finder__more" onClick={() => setShown(shown + PAGE_SIZE)}>
          Show {Math.min(hidden, PAGE_SIZE)} more of {hidden}
        </button>
      )}
    </section>
  );
}
