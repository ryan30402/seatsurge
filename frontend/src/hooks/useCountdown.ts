import { useEffect, useState } from 'react';

/**
 * The current time as component state, refreshed on an interval.
 *
 * Reading the clock through state (instead of calling Date.now() while rendering)
 * keeps renders pure and guarantees the component re-renders when time moves on.
 */
export function useNow(intervalMs = 1000, active = true): number {
  const [now, setNow] = useState(() => Date.now());

  useEffect(() => {
    if (!active) return;
    const tick = () => setNow(Date.now());
    const timer = window.setInterval(tick, intervalMs);
    // Browsers throttle timers in background tabs; catch up the moment the tab is visible again.
    document.addEventListener('visibilitychange', tick);
    return () => {
      window.clearInterval(timer);
      document.removeEventListener('visibilitychange', tick);
    };
  }, [intervalMs, active]);

  return now;
}

/**
 * Whole seconds remaining until `deadline` (an ISO timestamp).
 *
 * Derived from the wall clock on every tick rather than by decrementing a counter: a
 * decrementing clock drifts whenever a tick is delayed and would show time the buyer
 * no longer has.
 */
export function useCountdown(deadline: string | null | undefined): number {
  const now = useNow(1000, Boolean(deadline));
  if (!deadline) return 0;
  return Math.max(0, Math.ceil((new Date(deadline).getTime() - now) / 1000));
}
