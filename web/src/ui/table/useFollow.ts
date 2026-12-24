import { useContext, useEffect, useRef } from 'react';

import { PaneShown } from '../splitPane.ts';

/** A held arrow key passes rows faster than this; only where it stops, and one row in each pause, is opened. */
const PAUSE_MS = 150;

/**
 * Takes the pane beside the list along with the focus. A single press opens its row at once; a held key does not open,
 * and so does not read, every row it passes.
 */
export function useFollow<T>(onFollow: ((row: T) => void) | undefined): (row: T) => void {
  const shown = useContext(PaneShown);
  const last = useRef(Number.NEGATIVE_INFINITY);
  const timer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  const latest = useRef(onFollow);
  latest.current = onFollow;
  useEffect(() => () => globalThis.clearTimeout(timer.current), []);

  return (row) => {
    globalThis.clearTimeout(timer.current);
    if (!latest.current || !shown?.()) return;
    const open = () => {
      // The reader may have closed the pane during the pause.
      if (!shown()) return;
      last.current = performance.now();
      latest.current?.(row);
    };
    const wait = last.current + PAUSE_MS - performance.now();
    if (wait <= 0) open();
    else timer.current = globalThis.setTimeout(open, wait);
  };
}
