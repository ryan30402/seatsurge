import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { groupSeats } from '../lib/seatMap';
import { row } from '../test/fixtures';
import { SeatMap } from './SeatMap';

function renderMap(options: { selected?: number[]; readOnly?: boolean } = {}) {
  const onToggle = vi.fn();
  const seats = row('AVAILABLE', 'AVAILABLE', 'HELD', 'SOLD');
  render(
    <SeatMap
      sections={groupSeats(seats)}
      selectedIds={options.selected ?? []}
      onToggle={onToggle}
      readOnly={options.readOnly}
    />,
  );
  return { onToggle, seats };
}

describe('SeatMap', () => {
  it('describes every seat with its row, number, price and state', () => {
    renderMap({ selected: [2] });
    const rowA = screen.getByRole('group', { name: 'Row A' });

    expect(within(rowA).getByRole('button', { name: 'Row A, seat 1, $50, available' })).toBeEnabled();
    expect(within(rowA).getByRole('button', { name: 'Row A, seat 2, $50, selected' })).toHaveAttribute(
      'aria-pressed',
      'true',
    );
    expect(within(rowA).getByRole('button', { name: /seat 3, \$50, in someone’s cart/ })).toBeDisabled();
    expect(within(rowA).getByRole('button', { name: /seat 4, \$50, sold/ })).toBeDisabled();
  });

  it('summarises each section', () => {
    renderMap();

    expect(screen.getByRole('heading', { name: 'Floor' })).toBeInTheDocument();
    expect(screen.getByText('$50 each, 2 seats left')).toBeInTheDocument();
  });

  it('reports a click on an available seat', async () => {
    const { onToggle, seats } = renderMap();

    await userEvent.click(screen.getByRole('button', { name: /seat 1,/ }));

    expect(onToggle).toHaveBeenCalledExactlyOnceWith(seats[0]);
  });

  it('in read-only mode nothing new can be picked, but an existing pick can still be put back', async () => {
    const { onToggle } = renderMap({ selected: [2], readOnly: true });

    expect(screen.getByRole('button', { name: /seat 1,/ })).toBeDisabled();
    await userEvent.click(screen.getByRole('button', { name: /seat 2,/ }));

    expect(onToggle).toHaveBeenCalledTimes(1);
  });
});
