import { useCallback, useEffect, useRef, useState } from 'react';

import { ApiError, request as apiRequest } from '../../kernel/api/request.ts';
import type { components } from '../../kernel/api/schema.d.ts';
import { messagesBase } from './api.ts';
import type { ExportRecord } from './exportPage.ts';

type Schemas = components['schemas'];

/** The newest records a followed log keeps in view. Older ones are dropped, and the view says so. */
export const MAX_FOLLOW_ROWS = 1_000;

/** How long rows released by a resume are marked, for their fade. */
const RELEASED_MS = 200;

/** The gaps kept to show; a tail left running for hours must not grow without bound. */
const MAX_GAPS = 50;

/** Retention removed records before the tail read them. */
export interface TailGap {
  partition: number;
  from: number;
  to: number;
  lost: number;
}

/** A partition with more new records than one poll reads. */
export interface TailBehind {
  partition: number;
  lag: number;
}

/**
 * - `connecting`: the ticket is being asked for, or the stream is opening.
 * - `following`: the stream is open and delivering.
 * - `failed`: the server refused, or sent an error frame; `error` says why. The stream has ended.
 * - `disconnected`: the connection dropped. It is not restarted silently: Retry follows from the log end again.
 */
export type FollowStatus = 'idle' | 'connecting' | 'following' | 'failed' | 'disconnected';

export interface LogTail {
  status: FollowStatus;
  /** Newest first, at most {@link MAX_FOLLOW_ROWS}. */
  records: ExportRecord[];
  /** The keys of rows a resume just released, for their fade. */
  releasedKeys: ReadonlySet<string>;
  /** True once records were dropped to stay within the bound. */
  discarding: boolean;
  paused: boolean;
  /** Records that arrived while paused and wait to be shown. */
  waiting: number;
  /** True when more arrived while paused than the bound keeps, so the oldest waiting ones were dropped. */
  droppedWhilePaused: boolean;
  behind: TailBehind[];
  gaps: TailGap[];
  error: ApiError | null;
  pause: () => void;
  resume: () => void;
  /** Follow again, from the log end. */
  retry: () => void;
}

export interface LogTailRequest {
  /** Follow only when true; turning it off closes the stream. */
  enabled: boolean;
  /** One partition to follow, or every partition. */
  partition?: number;
  filter?: string;
}

/** A record's identity: an offset repeats across partitions. */
export function tailKey(record: ExportRecord): string {
  return `${record.row.partition}:${record.row.position}`;
}

function parse<T>(event: Event): T | null {
  try {
    return JSON.parse((event as MessageEvent).data) as T;
  } catch {
    return null;
  }
}

function newest(batch: ExportRecord[], previous: ExportRecord[]): ExportRecord[] {
  const next = [...[...batch].reverse(), ...previous];
  return next.length > MAX_FOLLOW_ROWS ? next.slice(0, MAX_FOLLOW_ROWS) : next;
}

/**
 * Follow a topic from its end: a ticket is posted, then an `EventSource` reads the single-use stream (ADR-0241).
 * No consumer group joins and no offset is committed. Records go into a buffer that one animation frame writes, so a
 * busy log is one render per frame. Pausing holds records back without stopping the stream. Closing the stream, by
 * turning Follow off or leaving the page, is what stops the server reading.
 */
export function useLogTail(clusterId: string, resourceId: string | undefined, request: LogTailRequest): LogTail {
  const { enabled, partition, filter } = request;
  const [records, setRecords] = useState<ExportRecord[]>([]);
  const [releasedKeys, setReleasedKeys] = useState<ReadonlySet<string>>(new Set());
  const [status, setStatus] = useState<FollowStatus>('idle');
  const [error, setError] = useState<ApiError | null>(null);
  const [behind, setBehind] = useState<TailBehind[]>([]);
  const [gaps, setGaps] = useState<TailGap[]>([]);
  const [paused, setPaused] = useState(false);
  const [waiting, setWaiting] = useState(0);
  const [droppedWhilePaused, setDroppedWhilePaused] = useState(false);
  const [nonce, setNonce] = useState(0);

  const held = useRef<ExportRecord[]>([]);
  const pausedRef = useRef(false);
  const arrived = useRef<ExportRecord[]>([]);
  // A burst between two frames larger than the bound lost records before they were held.
  const overflowed = useRef(false);
  const frame = useRef<number | null>(null);
  const timer = useRef<ReturnType<typeof setTimeout> | null>(null);

  const flush = useCallback(() => {
    if (frame.current !== null) cancelAnimationFrame(frame.current);
    frame.current = null;
    const batch = arrived.current;
    if (batch.length === 0) return;
    arrived.current = [];
    if (pausedRef.current) {
      const before = held.current.length;
      held.current = newest(batch, held.current);
      // More than the bound arrived while paused: the oldest waiting records are gone, and the view says so.
      if (before + batch.length > MAX_FOLLOW_ROWS || overflowed.current) setDroppedWhilePaused(true);
      overflowed.current = false;
      setWaiting(held.current.length);
      return;
    }
    setRecords((previous) => newest(batch, previous));
  }, []);

  const pause = useCallback(() => {
    pausedRef.current = true;
    setPaused(true);
  }, []);

  const resume = useCallback(() => {
    flush();
    pausedRef.current = false;
    setPaused(false);
    const release = held.current;
    held.current = [];
    setWaiting(0);
    setDroppedWhilePaused(false);
    if (release.length === 0) return;
    setRecords((previous) => {
      // The held records are newer than every one shown, and already newest first.
      const next = [...release, ...previous];
      return next.length > MAX_FOLLOW_ROWS ? next.slice(0, MAX_FOLLOW_ROWS) : next;
    });
    setReleasedKeys(new Set(release.map(tailKey)));
    if (timer.current) clearTimeout(timer.current);
    timer.current = setTimeout(() => setReleasedKeys(new Set()), RELEASED_MS);
  }, [flush]);

  const retry = useCallback(() => setNonce((n) => n + 1), []);

  useEffect(() => {
    if (!enabled || !resourceId) {
      setStatus('idle');
      return;
    }
    setRecords([]);
    setReleasedKeys(new Set());
    setError(null);
    setBehind([]);
    setGaps([]);
    setWaiting(0);
    setDroppedWhilePaused(false);
    overflowed.current = false;
    setPaused(false);
    setStatus('connecting');
    held.current = [];
    arrived.current = [];
    pausedRef.current = false;

    let settled = false;
    let abandoned = false;
    let source: EventSource | null = null;

    const fail = (problem: ApiError) => {
      flush();
      settled = true;
      setError(problem);
      setStatus('failed');
      source?.close();
    };

    const listen = (stream: EventSource) => {
      stream.onopen = () => setStatus((previous) => (previous === 'connecting' ? 'following' : previous));
      stream.addEventListener('record', (event) => {
        const frameRecord = parse<Schemas['LogTailRecordView']>(event);
        if (!frameRecord) return;
        arrived.current.push({
          row: frameRecord.row,
          headers: frameRecord.headers,
          decoded: frameRecord.decoded,
          decodedKey: frameRecord.decodedKey,
        });
        if (arrived.current.length > MAX_FOLLOW_ROWS) {
          arrived.current.shift();
          overflowed.current = true;
        }
        frame.current ??= requestAnimationFrame(() => {
          frame.current = null;
          flush();
        });
      });
      stream.addEventListener('gap', (event) => {
        const gap = parse<TailGap>(event);
        if (gap) setGaps((previous) => [...previous, gap].slice(-MAX_GAPS));
      });
      stream.addEventListener('behind', (event) => {
        const lag = parse<TailBehind>(event);
        if (lag) setBehind((previous) => [...previous.filter((b) => b.partition !== lag.partition), lag]);
      });
      stream.addEventListener('caughtUp', (event) => {
        const caught = parse<{ partition: number }>(event);
        if (caught) setBehind((previous) => previous.filter((b) => b.partition !== caught.partition));
      });
      // The server's own refusal, as a problem body. Not the connection's `error` event, which has no body.
      stream.addEventListener('error', (event) => {
        const problem = parse<Record<string, unknown>>(event);
        if (!problem) return;
        fail(new ApiError(typeof problem.status === 'number' ? problem.status : 500, problem));
      });
      stream.onerror = () => {
        if (settled) return;
        stream.close();
        flush();
        setStatus('disconnected');
      };
    };

    void (async () => {
      try {
        const base = messagesBase(clusterId, resourceId);
        const ticket = await apiRequest<Schemas['LogTailTicketView']>(`${base}/tail`, {
          method: 'POST',
          body: JSON.stringify({ partition: partition ?? null, filter: filter || null }),
        });
        if (abandoned) return;
        source = new EventSource(`/api/v1${base}/tail/stream?ticket=${encodeURIComponent(ticket.ticket)}`);
        listen(source);
      } catch (e) {
        if (abandoned) return;
        fail(e instanceof ApiError ? e : new ApiError(500, { detail: String(e) }));
      }
    })();

    return () => {
      abandoned = true;
      source?.close();
      if (frame.current !== null) cancelAnimationFrame(frame.current);
      frame.current = null;
      if (timer.current) clearTimeout(timer.current);
    };
  }, [clusterId, resourceId, enabled, partition, filter, nonce, flush]);

  return {
    status,
    records,
    releasedKeys,
    discarding: records.length >= MAX_FOLLOW_ROWS,
    paused,
    waiting,
    droppedWhilePaused,
    behind,
    gaps,
    error,
    pause,
    resume,
    retry,
  };
}
