/**
 * What a part of `ui/` keeps in the browser's storage is also what an account keeps on the server. `ui/` knows no server,
 * so it only says that a key changed; `kernel/preferences` listens and sends it.
 */
const listeners = new Set<(key: string) => void>();

/** Says that the stored value under `key` was changed by the viewer. */
export function announceStored(key: string): void {
  for (const listener of listeners) listener(key);
}

/** Calls `listener` with each key the viewer changes; the result stops it. */
export function onStored(listener: (key: string) => void): () => void {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}
