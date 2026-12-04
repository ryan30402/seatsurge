import { act, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { Countdown } from './Countdown';

const START = new Date('2026-12-01T20:00:00Z');
const inSeconds = (seconds: number) => new Date(START.getTime() + seconds * 1000).toISOString();

beforeEach(() => {
  vi.useFakeTimers();
  vi.setSystemTime(START);
});

afterEach(() => vi.useRealTimers());

describe('Countdown', () => {
  it('shows minutes and seconds, and speaks in whole minutes', () => {
    render(<Countdown deadline={inSeconds(125)} label="left to pay" />);

    expect(screen.getByRole('timer')).toHaveTextContent('2:05');
    expect(screen.getByText('About 3 minutes left.')).toBeInTheDocument();
  });

  it('turns urgent in the last minute', () => {
    render(<Countdown deadline={inSeconds(62)} label="left to pay" />);
    const timer = screen.getByRole('timer');
    expect(timer).not.toHaveClass('countdown--urgent');

    act(() => vi.advanceTimersByTime(2000));

    expect(timer).toHaveClass('countdown--urgent');
    expect(timer).toHaveTextContent('1:00');
  });

  it('says so when time is up', () => {
    render(<Countdown deadline={inSeconds(1)} label="left to pay" />);

    act(() => vi.advanceTimersByTime(5000));

    expect(screen.getByRole('timer')).toHaveTextContent('0:00');
    expect(screen.getByText('Time is up.')).toBeInTheDocument();
  });
});
