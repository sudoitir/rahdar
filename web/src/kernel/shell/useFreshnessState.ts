import { usePendingChange, usePollingPaused } from '../api/polling.ts';
import { useStreamStatus } from '../stream/useClusterStream.ts';
import { toServerMs } from '../time/time.ts';
import { useFreshness } from './useFreshness.ts';

export type FreshnessState = 'live' | 'polling' | 'reconnecting' | 'offline' | 'paused';

/**
 * Why the screen is offline, which decides what the banner may claim: `unreachable` when Rahdar gave no answer (no
 * response, a gateway's error, the stream given up on), `failing` when it answers but every request the screen
 * depends on fails.
 */
export type OfflineCause = 'unreachable' | 'failing';

const STREAM_STATE: Record<string, FreshnessState> = {
  live: 'live',
  reconnecting: 'reconnecting',
  connecting: 'reconnecting',
  offline: 'offline',
};

/**
 * Why the screen is offline, or null when it is not. One view's own failed request is not offline: Rahdar answered
 * it, the view's `ErrorState` says why, and the rest of the screen is current. Offline is the server not answering,
 * or every observed request failing, so that nothing on the screen is current.
 */
export function offlineCause(
  freshness: Readonly<{ unreachable: boolean; failing: number; observed: number }>,
  stream: string | null,
): OfflineCause | null {
  if (freshness.unreachable || stream === 'offline') return 'unreachable';
  if (freshness.observed > 0 && freshness.failing === freshness.observed) return 'failing';
  return null;
}

/** How current the screen is: paused, offline, live over the stream, reconnecting, or polling. */
export function freshnessState(paused: boolean, cause: OfflineCause | null, stream: string | null): FreshnessState {
  if (paused) return 'paused';
  if (cause) return 'offline';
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
 * `observed` is how many there are: zero means nothing on the page has loaded yet. `failing` is how many of them
 * are in error, which the mark's tooltip states when the screen is otherwise current. Nothing here ticks.
 */
export function useFreshnessState(): {
  state: FreshnessState;
  cause: OfflineCause | null;
  failing: number;
  updatedAt: Date | null;
  pending: boolean;
  observed: number;
} {
  const freshness = useFreshness();
  const { lastUpdatedAt, failing, observed } = freshness;
  const stream = useStreamStatus();
  const paused = usePollingPaused();
  const pending = usePendingChange();
  // `dataUpdatedAt` is TanStack's own `Date.now()`. Normalised onto Rahdar's timeline here, at the one boundary it
  // enters, so a subtraction against the server's now is not a comparison between two different clocks (`time.ts`).
  const updatedAt = lastUpdatedAt === null ? null : new Date(toServerMs(lastUpdatedAt));
  const cause = offlineCause(freshness, stream);
  return { state: freshnessState(paused, cause, stream), cause, failing, updatedAt, pending, observed };
}
