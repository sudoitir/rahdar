import type { AuditRetention, Hold } from '../auditfeed/index.ts';
import type { Chain, Check } from './api.ts';

/** A stretch of the axis, both ends from 0 to 100. */
export interface Stretch {
  from: number;
  to: number;
}

export interface Timeline {
  start: number;
  end: number;
  at: (ms: number) => number;
  /** Before the oldest entry: nothing there can be checked. */
  unproven: number;
  /** Null when the retention is not known to this reader. */
  records: Stretch | null;
  held: Stretch[];
  chained: Stretch;
  checked: Stretch | null;
  /** How far the check that runs has come. */
  running: Stretch | null;
  finding: number | null;
}

const DAY_MS = 86_400_000;

/** Whether records are deleted at some age; until the retention is known, they are taken to be. */
const kept = (retention?: AuditRetention) => !retention || Boolean(retention.cutoff);

function merged(stretches: Stretch[]): Stretch[] {
  const all: Stretch[] = [];
  for (const next of [...stretches].sort((a, b) => a.from - b.from)) {
    const last = all.at(-1);
    if (last && next.from <= last.to) last.to = Math.max(last.to, next.to);
    else all.push({ ...next });
  }
  return all;
}

/**
 * The trail on one axis of time: which records there are, which of them a hold keeps, which have an entry and which were
 * checked. Null until the time of the oldest entry is known.
 */
export function timelineOf({
  chain,
  check,
  running,
  times,
  retention,
  holds,
  now,
}: Readonly<{
  chain: Chain;
  check?: Check;
  running?: Check;
  /** The time of an entry, in ms. */
  times: ReadonlyMap<number, number>;
  retention?: AuditRetention;
  holds?: readonly Hold[];
  now: number;
}>): Timeline | null {
  const first = times.get(chain.firstEntry);
  const head = times.get(chain.headEntry);
  if (chain.headEntry === 0 || first === undefined || head === undefined) return null;

  const cutoff = retention?.cutoff ? Date.parse(retention.cutoff) : undefined;
  const oldest = Math.min(first, cutoff ?? first, now - DAY_MS);
  const span = now - oldest;
  const bounds = (holds ?? []).map(({ records: { from, to } }) => Date.parse(from ?? to ?? '') || oldest);
  // Holds can go back for years: then the axis begins later, and they run off it.
  const begin = Math.max(Math.min(oldest, ...bounds), oldest - span * 0.6);
  const start = begin - span * (kept(retention) ? 0.06 : 0.2);
  const end = now + span * 0.02;
  const at = (ms: number) => Math.min(100, Math.max(0, ((ms - start) / (end - start)) * 100));
  const stretch = (from: number, to: number): Stretch => ({ from: at(from), to: Math.max(at(from), at(to)) });
  /** Of the entries from one on to another, those that are still there. */
  const reach = (from: number | null | undefined, to: number | null | undefined): Stretch | null => {
    if (from == null || to == null || to < chain.firstEntry) return null;
    const a = times.get(Math.max(from, chain.firstEntry));
    const b = times.get(to);
    return a === undefined || b === undefined ? null : stretch(a, b);
  };

  let going: Stretch | null = null;
  if (running) {
    const begin = Math.max(running.entries.from ?? chain.firstEntry, chain.firstEntry);
    const all = running.entries.head - begin + 1;
    const part = all > 0 ? Math.min(1, running.entries.checked / all) : 0;
    const to = times.get(running.entries.head) ?? head;
    going = stretch(first, first + (to - first) * part);
  }
  // When every record of the trail has an entry, the oldest one compared is the oldest there is.
  const oldestRecord =
    check?.records.complete && check.records.from && check.records.withoutEntry === 0 && check.records.notChained === 0
      ? Date.parse(check.records.from)
      : start;
  const found = check?.finding?.entry;
  const foundAt = found === undefined ? undefined : times.get(Math.min(found, chain.headEntry));
  return {
    start,
    end,
    at,
    unproven: at(first),
    records: retention ? stretch(Math.max(cutoff ?? start, oldestRecord), now) : null,
    held: merged(
      (holds ?? [])
        .filter(({ records: { to } }) => !to || Date.parse(to) > start)
        .map(({ records: { from, to } }) =>
          stretch(from ? Date.parse(from) : start, Math.min(now, to ? Date.parse(to) : now)),
        ),
    ),
    chained: stretch(first, head),
    checked: check ? reach(check.entries.from, check.entries.to) : null,
    running: going,
    finding: foundAt === undefined ? null : at(foundAt),
  };
}

/** Whose times the picture needs. */
export function timedEntries(chain: Chain, check?: Check, running?: Check): number[] {
  if (chain.headEntry === 0) return [];
  const { firstEntry, headEntry } = chain;
  return [firstEntry, headEntry, check?.entries.from, check?.entries.to, check?.finding?.entry, running?.entries.head]
    .filter((entry) => entry != null)
    .map((entry) => Math.min(headEntry, Math.max(firstEntry, entry)));
}
