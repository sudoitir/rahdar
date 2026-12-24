import { useCallback, useEffect, useMemo } from 'react';
import { useNavigate, useSearch } from '@tanstack/react-router';

import { useServerNow } from './time.ts';
import { rangeSpec, type MetricRange } from './ranges.ts';
import { carryWindow, readWindow, type TimeWindow } from './window.ts';

export interface ShownWindow {
  /** What is shown: the address's window, the page's own default, or undefined for any time. */
  window: TimeWindow | undefined;
  /** The start as an instant; undefined for a window open at that end. */
  from: string | undefined;
  /** The end as an instant. While `live` it is the last whole bucket, so a list leaves it out to stay open to the present. */
  to: string | undefined;
  /** The window moves with the clock. */
  live: boolean;
  /** Shows another window here and on the pages opened next; undefined is any time. */
  choose: (next: TimeWindow | undefined) => void;
}

/**
 * The page's time window, read from the address (`window.ts`). A relative one advances in whole buckets, so its instants,
 * and the queries keyed by them, change once per bucket and not once per second (ADR-0055).
 */
export function useTimeWindow(fallback?: MetricRange): ShownWindow {
  const { range, from, to } = useSearch({ strict: false }) as Record<string, unknown>;
  const navigate = useNavigate();
  const named = useMemo(() => readWindow({ range, from, to }), [range, from, to]);
  const window = useMemo(() => named ?? (fallback && { range: fallback }), [named, fallback]);
  useEffect(() => {
    if (named) carryWindow(named);
  }, [named]);

  const live = window?.range !== undefined;
  const spec = rangeSpec(window?.range ?? '1h');
  const tick = useServerNow(spec.stepMs);
  const instants = useMemo(() => {
    if (!live) return { from: window?.from, to: window?.to };
    const end = Math.floor(tick / spec.stepMs) * spec.stepMs;
    return { from: new Date(end - spec.windowMs).toISOString(), to: new Date(end).toISOString() };
  }, [live, window, tick, spec]);

  const choose = useCallback(
    (next: TimeWindow | undefined) => {
      // Before the navigation: the route fills an address that names no window from what is carried.
      carryWindow(next);
      void navigate({
        to: '.',
        search: (prev: Record<string, unknown>) => ({
          ...prev,
          range: next?.range,
          from: next?.from,
          to: next?.to,
          page: undefined,
        }),
      });
    },
    [navigate],
  );

  return { window, ...instants, live, choose };
}
