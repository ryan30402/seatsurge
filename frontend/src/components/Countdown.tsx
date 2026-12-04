import { useCountdown } from '../hooks/useCountdown';
import { formatClock } from '../lib/format';

interface CountdownProps {
  deadline: string;
  label: string;
}

/**
 * The hold clock. Turns urgent in the last minute.
 *
 * The digits are hidden from assistive tech and replaced by an announcement that only
 * changes once a minute (and at 30 and 10 seconds), so a screen reader is not
 * interrupted every second.
 */
export function Countdown({ deadline, label }: CountdownProps) {
  const seconds = useCountdown(deadline);
  const urgent = seconds <= 60;

  return (
    <div className={`countdown${urgent ? ' countdown--urgent' : ''}`} role="timer">
      <span className="countdown__digits" aria-hidden="true">
        {formatClock(seconds)}
      </span>
      <span className="countdown__label">{label}</span>
      <span className="visually-hidden" aria-live="polite">
        {spokenTime(seconds)}
      </span>
    </div>
  );
}

function spokenTime(seconds: number): string {
  if (seconds <= 0) return 'Time is up.';
  if (seconds <= 10) return '10 seconds left.';
  if (seconds <= 30) return '30 seconds left.';
  const minutes = Math.ceil(seconds / 60);
  return `About ${minutes} ${minutes === 1 ? 'minute' : 'minutes'} left.`;
}
