import { act, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { useCountdown } from './useCountdown';

const START = new Date('2026-12-01T20:00:00Z');

beforeEach(() => {
  vi.useFakeTimers();
  vi.setSystemTime(START);
});

afterEach(() => vi.useRealTimers());

function inSeconds(seconds: number): string {
  return new Date(START.getTime() + seconds * 1000).toISOString();
}

describe('useCountdown', () => {
  it('counts down once a second', () => {
    const { result } = renderHook(() => useCountdown(inSeconds(90)));
    expect(result.current).toBe(90);

    act(() => vi.advanceTimersByTime(1000));
    expect(result.current).toBe(89);

    act(() => vi.advanceTimersByTime(29_000));
    expect(result.current).toBe(60);
  });

  it('stops at zero instead of going negative', () => {
    const { result } = renderHook(() => useCountdown(inSeconds(2)));

    act(() => vi.advanceTimersByTime(10_000));

    expect(result.current).toBe(0);
  });

  it('follows the wall clock, so a throttled background tab does not show stale time', () => {
    const { result } = renderHook(() => useCountdown(inSeconds(300)));

    // The tab was in the background: two minutes passed but no timer callback ran.
    act(() => {
      vi.setSystemTime(new Date(START.getTime() + 120_000));
      document.dispatchEvent(new Event('visibilitychange'));
    });

    expect(result.current).toBe(180);
  });

  it('is zero when there is no deadline', () => {
    const { result } = renderHook(() => useCountdown(null));
    expect(result.current).toBe(0);
  });
});
