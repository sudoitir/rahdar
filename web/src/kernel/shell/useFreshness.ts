import { useEffect, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';

import { ApiError } from '../api/request.ts';
import { isNetworkFailure } from '../../ui/errorReading.tsx';

/** What the header can say about the data on the screen right now (ADR-0052). */
export interface Freshness {
  /** Newest successful fetch among the queries this screen is observing, in epoch ms. */
  lastUpdatedAt: number | null;
  isFetching: boolean;
  /** How many of the observed queries are in error, a refusal (403, 404) aside. */
  failing: number;
  /**
   * Rahdar itself gave no answer (`serverUnanswered`) and nothing on the screen has succeeded since: a proxy's 503 for
   * one endpoint while the others keep answering is that view's own failure, not an unreachable server.
   */
  unreachable: boolean;
  /** How many queries the screen is observing. Zero means there is nothing to report. */
  observed: number;
}

/** The cache events after which the observed queries read differently. */
const SYNC_ON: ReadonlySet<string> = new Set(['updated', 'removed', 'observerAdded', 'observerRemoved']);

/** Rahdar answered and said this is not for the caller (403) or not there (404): it is reachable, so not offline. */
const refused = (error: unknown) => error instanceof ApiError && (error.status === 403 || error.status === 404);

/** What a proxy or gateway in front of Rahdar answers when Rahdar itself does not. */
const GATEWAY: ReadonlySet<number> = new Set([502, 503, 504]);

/**
 * Whether a failed request means Rahdar did not answer at all, rather than answered with a problem of its own.
 *
 * Rahdar answers every failure with a problem document that carries its `type` (ADR-0260). A gateway status with
 * no such document is the proxy speaking for a server it cannot reach; `fetch` rejecting (a `TypeError`) is no
 * response at all; a body that is not JSON (a `SyntaxError`) is a proxy's own error page. A 503 problem from one
 * endpoint is Rahdar answering, and stays that view's own error.
 */
export function serverUnanswered(error: unknown): boolean {
  if (error instanceof ApiError) return GATEWAY.has(error.status) && typeof error.problem.type !== 'string';
  // Only the TypeError fetch throws when nothing answers: a TypeError from the view's own code is a bug, not the server.
  return isNetworkFailure(error) || error instanceof SyntaxError;
}

const EMPTY: Freshness = { lastUpdatedAt: null, isFetching: false, failing: 0, unreachable: false, observed: 0 };

function same(a: Freshness, b: Freshness): boolean {
  return (
    a.lastUpdatedAt === b.lastUpdatedAt &&
    a.isFetching === b.isFetching &&
    a.failing === b.failing &&
    a.unreachable === b.unreachable &&
    a.observed === b.observed
  );
}

/**
 * Freshness derived from the query cache rather than wired per screen.
 *
 * The queries with **active observers** are exactly the ones the screen on the
 * display depends on, so no screen can forget to opt in and a screen added later
 * is covered the day it is written. A query nobody is watching has no freshness
 * worth reporting.
 *
 * `lastUpdatedAt` is the *newest* success, not the oldest: the oldest is
 * pessimistic in a misleading way — one slow background query would make a live
 * screen read as stale — and the honesty lives in `failing` and `unreachable`
 * instead: a server that does not answer puts the whole indicator into its offline
 * state, while one view's own failed request stays that view's `ErrorState`.
 */
export function useFreshness(): Freshness {
  const qc = useQueryClient();
  const [state, setState] = useState<Freshness>(EMPTY);

  useEffect(() => {
    const cache = qc.getQueryCache();

    const read = (): Freshness => {
      let lastUpdatedAt: number | null = null;
      let isFetching = false;
      let failing = 0;
      let unansweredAt = 0;
      let observed = 0;

      for (const query of cache.getAll()) {
        if (query.getObserversCount() === 0) continue;
        observed += 1;
        const s = query.state;
        if (s.dataUpdatedAt > 0 && (lastUpdatedAt === null || s.dataUpdatedAt > lastUpdatedAt)) {
          lastUpdatedAt = s.dataUpdatedAt;
        }
        if (s.fetchStatus === 'fetching') isFetching = true;
        if (s.status === 'error' && !refused(s.error)) {
          failing += 1;
          if (serverUnanswered(s.error)) unansweredAt = Math.max(unansweredAt, s.errorUpdatedAt);
        }
      }
      const unreachable = unansweredAt > 0 && (lastUpdatedAt === null || unansweredAt > lastUpdatedAt);
      return { lastUpdatedAt, isFetching, failing, unreachable, observed };
    };

    // One walk per cache event, not two. The cache notifies on every query state
    // transition, and this walks every query in it — at a few hundred observed
    // queries the second read was pure waste on the hottest path in the shell.
    const sync = () => {
      const next = read();
      setState((prev) => (same(prev, next) ? prev : next));
    };

    sync();
    // Only these events change what `read` reports. The others (`added`, `observerResultsUpdated`,
    // `observerOptionsUpdated`) fire while a component renders its `useQuery`, and setting state from one
    // is React's "cannot update a component while rendering a different component".
    return cache.subscribe((event) => {
      if (SYNC_ON.has(event.type)) sync();
    });
  }, [qc]);

  return state;
}
