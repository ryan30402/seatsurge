import type { Seat } from '../api/types';
import { formatMoney, pluralize } from '../lib/format';
import type { SeatSection } from '../lib/seatMap';

interface SeatMapProps {
  sections: SeatSection[];
  selectedIds: number[];
  onToggle: (seat: Seat) => void;
  /** Read-only: the map still shows live availability, but nothing can be picked. */
  readOnly?: boolean;
  /** Seats to point out without selecting them, e.g. the listing under the pointer. */
  previewIds?: number[];
  /** Sections whose cheapest seat costs more than this are dimmed. */
  maxPriceCents?: number | null;
}

type SeatState = 'selected' | 'available' | 'held' | 'sold';

const STATE_WORDS: Record<SeatState, string> = {
  selected: 'selected',
  available: 'available',
  held: 'in someone’s cart',
  sold: 'sold',
};

const NO_IDS: number[] = [];

export function SeatMap({
  sections,
  selectedIds,
  onToggle,
  readOnly = false,
  previewIds = NO_IDS,
  maxPriceCents = null,
}: SeatMapProps) {
  const selected = new Set(selectedIds);
  const previewed = new Set(previewIds);

  return (
    <div className="seatmap">
      <div className="seatmap__stage">Stage</div>
      {sections.map((section) => (
        <section
          className="seatmap__section"
          key={section.name}
          aria-label={`${section.name} section`}
          data-muted={maxPriceCents !== null && section.priceCents > maxPriceCents ? '' : undefined}
        >
          <header className="seatmap__section-head">
            <h3>{section.name}</h3>
            <p>
              {formatMoney(section.priceCents)} each, {pluralize(section.availableCount, 'seat')} left
            </p>
          </header>
          <div className="seatmap__rows">
            {section.rows.map((row) => (
              <div className="seatmap__row" key={row.label} role="group" aria-label={`Row ${row.label}`}>
                <span className="seatmap__row-label" aria-hidden="true">
                  {row.label}
                </span>
                {row.seats.map((seat) => {
                  const state = seatState(seat, selected);
                  // A selected seat stays clickable so it can be put back; everything
                  // else that is not available is inert.
                  const inert = state === 'held' || state === 'sold' || (readOnly && state !== 'selected');
                  return (
                    <button
                      key={seat.id}
                      type="button"
                      className="seat"
                      data-state={state}
                      data-preview={previewed.has(seat.id) ? '' : undefined}
                      title={`Row ${seat.row}, seat ${seat.number}: ${formatMoney(seat.priceCents)}`}
                      aria-pressed={state === 'selected'}
                      aria-label={`Row ${seat.row}, seat ${seat.number}, ${formatMoney(seat.priceCents)}, ${STATE_WORDS[state]}`}
                      disabled={inert}
                      onClick={() => onToggle(seat)}
                    >
                      {seat.number}
                    </button>
                  );
                })}
              </div>
            ))}
          </div>
        </section>
      ))}
    </div>
  );
}

function seatState(seat: Seat, selected: Set<number>): SeatState {
  if (selected.has(seat.id)) return 'selected';
  if (seat.status === 'AVAILABLE') return 'available';
  return seat.status === 'HELD' ? 'held' : 'sold';
}

/** Explains the four seat treatments. Each differs in fill and outline, not only in colour. */
export function SeatLegend() {
  return (
    <ul className="legend" aria-label="Seat map key">
      <li>
        <span className="seat seat--sample" data-state="available" /> Available
      </li>
      <li>
        <span className="seat seat--sample" data-state="selected" /> Your pick
      </li>
      <li>
        <span className="seat seat--sample" data-state="held" /> In someone’s cart
      </li>
      <li>
        <span className="seat seat--sample" data-state="sold" /> Sold
      </li>
    </ul>
  );
}
