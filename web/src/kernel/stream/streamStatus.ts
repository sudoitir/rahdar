import { useSyncExternalStore } from 'react';

/** What the UI reports about the live connection (ADR-0052). */
export type StreamStatus = 'connecting' | 'live' | 'reconnecting' | 'offline';

/**
 * The stream's state as a module-level store rather than a React context.
 *
 * The freshness indicator lives in the application header, which renders *above*
 * the cluster route that mounts the stream — a provider could never reach it
 * without hoisting the mount out of `ClusterLayout` and changing where the stream
 * belongs (ADR-0018). A store sidesteps the ordering entirely, and matches the
 * pause signal in `polling.ts`.
 *
 * Every mounted stream owns one entry (a cluster's, a view's own, or the estate's), and the store reports the worst of them: the cluster's
 * stream and a view's own live feed can be mounted together, and one tearing down must not
 * clear, or hide a failure of, the other. `null` means no stream is mounted, which is the truth
 * on an estate page no plugin listens on, and is rendered as "no live stream here", not as an error.
 */
const SEVERITY: Record<StreamStatus, number> = { live: 0, connecting: 1, reconnecting: 2, offline: 3 };
const owned = new Map<symbol, StreamStatus>();
let current: StreamStatus | null = null;
const statusListeners = new Set<() => void>();

/** Set one stream's status, or drop it with `null`, and notify when the worst of them changed. */
export function publish(owner: symbol, next: StreamStatus | null) {
  if (next === null) owned.delete(owner);
  else owned.set(owner, next);
  let worst: StreamStatus | null = null;
  for (const status of owned.values()) {
    if (worst === null || SEVERITY[status] > SEVERITY[worst]) worst = status;
  }
  if (current === worst) return;
  current = worst;
  for (const l of statusListeners) l();
}

/** The live-stream state, or `null` on a route that mounts no stream. */
export function useStreamStatus(): StreamStatus | null {
  return useSyncExternalStore(
    (listener) => {
      statusListeners.add(listener);
      return () => {
        statusListeners.delete(listener);
      };
    },
    () => current,
    () => null,
  );
}
