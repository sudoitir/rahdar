import { useCallback, useEffect, useReducer, useRef } from 'react';

import { ApiError, request as apiRequest } from '../../kernel/api/request.ts';
import {
  searchStreamUrl,
  type SearchClusterEvent,
  type SearchDoneEvent,
  type SearchGroupsEvent,
  type SearchHistogramEvent,
  type SearchPlan,
  type SearchProgressEvent,
  type SearchRequest,
  type SearchRow,
  type SearchStarted,
  type SearchTailEvent,
} from './api.ts';

/**
 * The most rows a tail keeps. A tail runs for as long as it is left running, so without a bound the list is a memory
 * leak; the view says so when it starts discarding (ADR-0056).
 */
export const MAX_TAIL_ROWS = 2_000;

/**
 * What the search is doing.
 *
 * - `starting`: the request is posted and the stream is not open yet.
 * - `running`: the stream is open and clusters are answering.
 * - `tailing`: a tail is open; it ends only when it is stopped.
 * - `complete`, `partial`, `stopped`: the server's `done`. A stopped search is never complete, and keeps its rows.
 * - `failed`: refused or the stream failed before `done`; `error` says why.
 * - `disconnected`: the stream dropped. The search is not silently run again, because that would write a second
 *   audit record for one intent and fan out a second time.
 */
export type StreamStatus =
  'idle' | 'starting' | 'running' | 'tailing' | 'complete' | 'partial' | 'stopped' | 'failed' | 'disconnected';

export interface StreamState {
  status: StreamStatus;
  mode: 'RUN' | 'TAIL';
  queryId: string | null;
  plan: SearchPlan | null;
  /** In order of first appearance; the strip sorts them for display. */
  clusters: SearchClusterEvent[];
  /** What the grid shows. Its order is frozen: a tail's new rows wait in `waiting` until the operator merges them. */
  rows: SearchRow[];
  waiting: SearchRow[];
  progress: SearchProgressEvent | null;
  histogram: SearchHistogramEvent | null;
  groups: SearchGroupsEvent | null;
  tail: SearchTailEvent | null;
  done: SearchDoneEvent | null;
  error: ApiError | null;
  /** True once a tail has dropped its oldest rows to stay within its bound. */
  discarding: boolean;
  /** Counts the searches started, and stays the same through a retry and a continuation. */
  runId: number;
  /** The operator has scrolled or selected a row, so a row no longer moves under them. */
  frozen: boolean;
  /** This run is a fresh search whose rows the server's order places; a retry or a continuation keeps what is shown. */
  placing: boolean;
}

export const INITIAL_STREAM: StreamState = {
  status: 'idle',
  mode: 'RUN',
  queryId: null,
  plan: null,
  clusters: [],
  rows: [],
  waiting: [],
  progress: null,
  histogram: null,
  groups: null,
  tail: null,
  done: null,
  error: null,
  discarding: false,
  runId: 0,
  frozen: false,
  placing: false,
};

/**
 * A row's identity, made by the server so `done.order` names the same rows. It is never rebuilt here: ids are
 * node-local and a Classic id is more than a number holds, and each system says what makes a row its own.
 */
export function searchRowKey(row: SearchRow): string {
  return row.key;
}

type Begin = { kind: 'fresh' } | { kind: 'retry'; only: string[] } | { kind: 'more' };

export type StreamAction =
  | { type: 'begin'; begin: Begin; mode: 'RUN' | 'TAIL' }
  | { type: 'started'; started: SearchStarted }
  | { type: 'cluster'; event: SearchClusterEvent }
  | { type: 'rows'; rows: SearchRow[] }
  | { type: 'progress'; event: SearchProgressEvent }
  | { type: 'histogram'; event: SearchHistogramEvent }
  | { type: 'groups'; event: SearchGroupsEvent }
  | { type: 'tail'; event: SearchTailEvent }
  | { type: 'done'; event: SearchDoneEvent }
  | { type: 'fail'; error: ApiError }
  | { type: 'dropped' }
  | { type: 'merge' }
  | { type: 'freeze' };

const DONE_STATUS = { COMPLETE: 'complete', PARTIAL: 'partial', STOPPED: 'stopped' } as const;

/** The first rows a search delivers are shown at once; only a tail's later rows wait to be merged. */
function addRows(state: StreamState, incoming: SearchRow[]): StreamState {
  if (state.mode !== 'TAIL') {
    const seen = new Set(state.rows.map(searchRowKey));
    const fresh = incoming.filter((r) => !seen.has(searchRowKey(r)));
    return fresh.length === 0 ? state : { ...state, rows: [...state.rows, ...fresh] };
  }
  const known = new Set([...state.rows, ...state.waiting].map(searchRowKey));
  const fresh = incoming.filter((r) => !known.has(searchRowKey(r))).reverse();
  if (fresh.length === 0) return state;
  if (state.rows.length === 0 && state.waiting.length === 0) {
    return { ...state, rows: fresh };
  }
  const waiting = [...fresh, ...state.waiting];
  return { ...state, waiting: waiting.slice(0, MAX_TAIL_ROWS) };
}

/**
 * A query with ORDER BY streams its rows as they are read, so the server's `done` says which rows are the answer and
 * in what order across every cluster. Until then the rows are in arrival order. Once the operator has scrolled or
 * selected, nothing moves: only the rows outside the answer go, and the rest keep their places.
 */
function place(state: StreamState, order: string[]): StreamState {
  if (state.frozen) {
    const wanted = new Set(order);
    return { ...state, rows: state.rows.filter((r) => wanted.has(searchRowKey(r))) };
  }
  const byKey = new Map(state.rows.map((r) => [searchRowKey(r), r]));
  return { ...state, rows: order.map((k) => byKey.get(k)).filter((r): r is SearchRow => r !== undefined) };
}

export function streamReducer(state: StreamState, action: StreamAction): StreamState {
  switch (action.type) {
    case 'begin': {
      const { begin, mode } = action;
      if (begin.kind === 'fresh') {
        return { ...INITIAL_STREAM, status: 'starting', mode, runId: state.runId + 1, placing: mode === 'RUN' };
      }
      if (begin.kind === 'retry') {
        const only = new Set(begin.only);
        return {
          ...state,
          status: 'starting',
          mode: 'RUN',
          rows: state.rows.filter((r) => !only.has(r.clusterId)),
          placing: false,
          waiting: [],
          done: null,
          error: null,
          progress: null,
        };
      }
      return { ...state, status: 'starting', mode: 'RUN', done: null, error: null, placing: false };
    }
    case 'started':
      return {
        ...state,
        status: state.mode === 'TAIL' ? 'tailing' : 'running',
        queryId: action.started.queryId,
        plan: action.started.plan,
      };
    case 'cluster': {
      const at = state.clusters.findIndex((c) => c.clusterId === action.event.clusterId);
      const clusters = [...state.clusters];
      if (at < 0) clusters.push(action.event);
      else clusters[at] = action.event;
      return { ...state, clusters };
    }
    case 'rows':
      return addRows(state, action.rows);
    case 'progress':
      return { ...state, progress: action.event };
    case 'histogram':
      return { ...state, histogram: action.event };
    case 'groups':
      return { ...state, groups: action.event };
    case 'tail':
      return { ...state, tail: action.event };
    case 'done': {
      const next = { ...state, status: DONE_STATUS[action.event.status], done: action.event };
      return state.placing && action.event.order ? place(next, action.event.order) : next;
    }
    case 'fail':
      return { ...state, status: 'failed', error: action.error };
    case 'dropped':
      return state.status === 'running' || state.status === 'tailing' || state.status === 'starting'
        ? { ...state, status: 'disconnected' }
        : state;
    case 'freeze':
      return state.frozen ? state : { ...state, frozen: true };
    case 'merge': {
      if (state.waiting.length === 0) return state;
      const merged = [...state.waiting, ...state.rows];
      const discarding = state.discarding || merged.length > MAX_TAIL_ROWS;
      return { ...state, rows: merged.slice(0, MAX_TAIL_ROWS), waiting: [], discarding };
    }
  }
}

function parse<T>(e: Event): T | null {
  try {
    return JSON.parse((e as MessageEvent).data) as T;
  } catch {
    return null;
  }
}

interface Last {
  query?: string;
  savedId?: string;
  mode: 'RUN' | 'TAIL';
}

/**
 * The page's one execution path: a started search is a ticket and a stream (ADR-0064, design 1.4).
 *
 * <p>The query text is posted and the stream opened by its single-use ticket, so no URL carries message predicates.
 * Events fold into one state by a pure reducer: clusters in order of first appearance, rows in arrival order, the
 * histogram and the groups as the server last said them. A retry runs only the failed clusters and replaces their rows;
 * "load next" continues from the cursor and keeps the order. Closing the stream is what releases the search on the
 * server, so the effect's cleanup closes it.
 */
export function useSqlStream() {
  const [state, dispatch] = useReducer(streamReducer, INITIAL_STREAM);
  const source = useRef<EventSource | null>(null);
  const last = useRef<Last | null>(null);
  // Bumped on every begin and on unmount, so a ticket answered late is dropped instead of opened.
  const token = useRef(0);

  const close = useCallback(() => {
    source.current?.close();
    source.current = null;
  }, []);

  useEffect(
    () => () => {
      token.current += 1;
      close();
    },
    [close],
  );

  const listen = useCallback(
    (stream: EventSource) => {
      // True once the server has said its piece: the close that follows ends a finished stream, not a dropped one.
      let settled = false;
      const on = <T>(name: string, apply: (data: T) => void) =>
        stream.addEventListener(name, (e) => {
          const data = parse<T>(e);
          if (data) apply(data);
        });
      on<SearchClusterEvent>('cluster', (event) => dispatch({ type: 'cluster', event }));
      on<{ rows: SearchRow[] }>('rows', ({ rows }) => dispatch({ type: 'rows', rows }));
      on<SearchProgressEvent>('progress', (event) => dispatch({ type: 'progress', event }));
      on<SearchHistogramEvent>('histogram', (event) => dispatch({ type: 'histogram', event }));
      on<SearchGroupsEvent>('groups', (event) => dispatch({ type: 'groups', event }));
      on<SearchTailEvent>('tail', (event) => dispatch({ type: 'tail', event }));
      on<SearchDoneEvent>('done', (event) => {
        settled = true;
        dispatch({ type: 'done', event });
        stream.close();
      });
      // The server's own refusal carries a data frame; an EventSource's connection failure does not.
      stream.addEventListener('error', (e) => {
        const problem = 'data' in e ? parse<Record<string, unknown>>(e) : null;
        stream.close();
        if (problem) {
          settled = true;
          dispatch({
            type: 'fail',
            error: new ApiError(typeof problem.status === 'number' ? problem.status : 500, problem),
          });
        } else if (!settled) {
          dispatch({ type: 'dropped' });
        }
      });
      stream.onerror = () => {
        stream.close();
        if (!settled) dispatch({ type: 'dropped' });
      };
    },
    [dispatch],
  );

  const begin = useCallback(
    (body: SearchRequest, how: Begin) => {
      close();
      token.current += 1;
      const mine = token.current;
      dispatch({ type: 'begin', begin: how, mode: body.mode });
      void (async () => {
        try {
          const started = await apiRequest<SearchStarted>('/sql/query', { method: 'POST', body: JSON.stringify(body) });
          if (mine !== token.current) return;
          dispatch({ type: 'started', started });
          const stream = new EventSource(searchStreamUrl(started.ticket));
          source.current = stream;
          listen(stream);
        } catch (e) {
          if (mine !== token.current) return;
          dispatch({ type: 'fail', error: e instanceof ApiError ? e : new ApiError(500, { detail: String(e) }) });
        }
      })();
    },
    [close, listen],
  );

  /** Start a search from the query text, or from a saved query by id. */
  const start = useCallback(
    (what: { query: string } | { savedId: string }, mode: 'RUN' | 'TAIL' = 'RUN') => {
      last.current = { ...what, mode };
      begin({ ...what, mode }, { kind: 'fresh' });
    },
    [begin],
  );

  /** Run only the clusters that failed again, keeping every other cluster's rows. */
  const retry = useCallback(
    (clusterIds: string[]) => {
      if (!last.current || !state.queryId || clusterIds.length === 0) return;
      const { query, savedId } = last.current;
      begin(
        { query, savedId, mode: 'RUN', only: clusterIds, parentId: state.queryId },
        { kind: 'retry', only: clusterIds },
      );
    },
    [begin, state.queryId],
  );

  /** Continue a search stopped by a bound: the next rows are appended after the ones shown. */
  const loadMore = useCallback(() => {
    const cursor = state.done?.more?.cursor;
    if (!last.current || !state.queryId || !cursor) return;
    const { query, savedId } = last.current;
    begin({ query, savedId, mode: 'RUN', parentId: state.queryId, after: cursor }, { kind: 'more' });
  }, [begin, state.queryId, state.done]);

  /** Ask the server to stop. Its stream ends with `done` STOPPED and the rows so far are kept. */
  const stop = useCallback(() => {
    const id = state.queryId;
    // A start still in flight (a fresh one, or a retry that kept the earlier id) has nothing to stop on the server yet.
    if (!id || state.status === 'starting') {
      token.current += 1;
      close();
      dispatch({
        type: 'done',
        event: { status: 'STOPPED', bound: 'USER', matchedAtLeast: 0, more: null, order: null },
      });
      return;
    }
    apiRequest<void>(`/sql/queries/${encodeURIComponent(id)}/stop`, { method: 'POST' }).catch(() => {
      // The search is not the caller's any more, or already over: the stream says how it ended; if it is gone, say it here.
      if (source.current === null) {
        dispatch({
          type: 'done',
          event: { status: 'STOPPED', bound: 'USER', matchedAtLeast: 0, more: null, order: null },
        });
      }
    });
  }, [state.queryId, state.status, close]);

  const showNew = useCallback(() => dispatch({ type: 'merge' }), []);
  const freeze = useCallback(() => dispatch({ type: 'freeze' }), []);

  return { ...state, start, retry, loadMore, stop, showNew, freeze };
}

export type SqlStream = ReturnType<typeof useSqlStream>;
