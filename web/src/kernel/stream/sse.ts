/** What both of the console's event streams share: the server's control frames and how to reconnect (ADR-0052). */

/** The server's keep-alive (`SseHub.PING`). Not a topic — every subscriber gets it. */
export const PING = 'ping';
/** The server is about to close this stream (`SseHub.RECONNECT`): reconnect at once, without backoff. */
export const RECONNECT = 'reconnect';
/**
 * The server closed this stream for a newer one of the same user past their limit (`SseHub.EVICTED`): wait
 * until the tab is in use again before reconnecting, or the user's tabs would keep closing each other.
 */
export const EVICTED = 'evicted';
/** Frames were lost (`SseHub.RESYNC`): the bus came back, or a replay was capped. Refetch the views. */
export const RESYNC = 'resync';

const BACKOFF_FLOOR_MS = 1_000;
const BACKOFF_CAP_MS = 30_000;
/**
 * A connection with no frame for this long is treated as dead. Comfortably above
 * the server's keep-alive interval so one missed beat is not read as death; if
 * `sse.heartbeat-interval` is raised past a third of this, raise this with it.
 */
export const SILENCE_MS = 45_000;
/** Failures past this read as "the server is gone", not "the connection blipped". */
export const OFFLINE_AFTER = 3;

const reconnectListeners = new Set<() => void>();

/**
 * Asks every mounted stream to stop waiting: one that is backing off clears its timer and connects at once. A stream
 * that is open, or already connecting, is left alone. What "Retry now" in the freshness banner does.
 */
export function reconnectStreamsNow(): void {
  for (const listener of [...reconnectListeners]) listener();
}

/** A stream hook's side of {@link reconnectStreamsNow}; returns what stops listening. */
export function onReconnectNow(listener: () => void): () => void {
  reconnectListeners.add(listener);
  return () => {
    reconnectListeners.delete(listener);
  };
}

/** Capped exponential backoff with full jitter, so a restart is not stampeded. */
export function backoff(failures: number): number {
  const ceiling = Math.min(BACKOFF_CAP_MS, BACKOFF_FLOOR_MS * 2 ** (failures - 1));
  return BACKOFF_FLOOR_MS + Math.random() * (ceiling - BACKOFF_FLOOR_MS);
}
