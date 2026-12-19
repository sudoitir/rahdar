import { usePendingChange, usePollingPaused } from '../api/polling.ts';
import { useStreamStatus } from '../stream/useClusterStream.ts';
import { toServerMs } from '../time/time.ts';
import { useFreshness } from './useFreshness.ts';

export type FreshnessState = 'live' | 'polling' | 'reconnecting' | 'offline' | 'paused';

const STREAM_STATE: Record<string, FreshnessState> = {
  live: 'live',
  reconnecting: 'reconnecting',
  connecting: 'reconnecting',
  offline: 'offline',
};

/** How current the screen is: paused, offline, live over the stream, reconnecting, or polling. */
export function freshnessState(paused: boolean, hasError: boolean, stream: string | null): FreshnessState {
  if (paused) return 'paused';
  if (hasError) return 'offline';
  return STREAM_STATE[stream ?? ''] ?? 'polling';
}

/**
 * What the header's mark and the banner under it both say, from one derivation (ADR-0052, ADR-0270).
 *
 * Stream health and data health are separate states. A cluster whose stream is down but whose queries are
 * succeeding is `polling`, not `offline`; conflating them would cry wolf on every proxy hiccup. A route that mounts
 * no stream is `polling` too, which is the literal truth there. Paused wins over offline, which wins over
 * reconnecting: paused is the operator's own choice, and resuming then shows the truth.
 *
 * `updatedAt` is the newest successful fetch among the queries the screen observes, on Rahdar's timeline.
 * `observed` is how many there are: zero means nothing on the page has loaded yet. Nothing here ticks.
 */
export function useFreshnessState(): {
  state: FreshnessState;
  updatedAt: Date | null;
  pending: boolean;
  observed: number;
} {
  const { lastUpdatedAt, hasError, observed } = useFreshness();
  const stream = useStreamStatus();
  const paused = usePollingPaused();
  const pending = usePendingChange();
  // `dataUpdatedAt` is TanStack's own `Date.now()`. Normalised onto Rahdar's timeline here, at the one boundary it
  // enters, so a subtraction against the server's now is not a comparison between two different clocks (`time.ts`).
  const updatedAt = lastUpdatedAt === null ? null : new Date(toServerMs(lastUpdatedAt));
  return { state: freshnessState(paused, hasError, stream), updatedAt, pending, observed };
}
