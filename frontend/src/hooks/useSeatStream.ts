import { useEffect, useRef, useState } from 'react';
import { api } from '../api/endpoints';
import type { SeatUpdate } from '../api/types';

export type StreamState = 'connecting' | 'live' | 'reconnecting';

interface Handlers {
  /** A seat changed hands somewhere. */
  onUpdate: (update: SeatUpdate) => void;
  /**
   * The stream (re)opened. Updates sent while it was down are gone for good, so the
   * caller should refetch the full seat map to catch up.
   */
  onOpen: () => void;
}

/**
 * Subscribes to live seat changes for one event over Server-Sent Events.
 *
 * EventSource reconnects on its own after a network drop; this hook only reports the
 * state so the UI can say when what it shows may be stale.
 */
export function useSeatStream(eventId: string | undefined, handlers: Handlers): StreamState {
  const [state, setState] = useState<StreamState>('connecting');
  // Keep the latest handlers without tearing the connection down on every render.
  const latest = useRef(handlers);
  useEffect(() => {
    latest.current = handlers;
  });

  useEffect(() => {
    if (!eventId || typeof EventSource === 'undefined') return;

    const source = new EventSource(api.seatStreamUrl(eventId));
    source.onopen = () => {
      setState('live');
      latest.current.onOpen();
    };
    source.onerror = () => setState('reconnecting');
    source.addEventListener('seats', (message) => {
      try {
        latest.current.onUpdate(JSON.parse((message as MessageEvent<string>).data) as SeatUpdate);
      } catch {
        // A malformed frame is not worth breaking the page over; the next refetch corrects it.
      }
    });

    return () => {
      source.close();
      setState('connecting');
    };
  }, [eventId]);

  return state;
}
