import { useEffect, useState } from 'react';

/** How long a page waits for the lists that change its first lines before it draws without them, ms. */
const PATIENCE = 1_500;

/**
 * True from the moment nothing loads, or patience ran out, and from then on: a page that several reads make up is drawn
 * once and does not move under the reader.
 */
export function useDrawnOnce(loading: boolean): boolean {
  const [ready, setReady] = useState(!loading);
  useEffect(() => {
    if (ready) return undefined;
    const timer = setTimeout(() => setReady(true), loading ? PATIENCE : 0);
    return () => clearTimeout(timer);
  }, [loading, ready]);
  return ready || !loading;
}
