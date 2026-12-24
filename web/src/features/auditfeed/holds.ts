import { absoluteLabel } from '../../kernel/time/time.ts';
import { instantOfWallClock, wallClockOf } from '../../kernel/time/timezone.ts';
import { formatNumber } from '../../ui/number.ts';
import type { AuditRetention, Hold, HoldRecords, ReleasePreview } from './api.ts';

/** A moment to the nanosecond, as far as the server writes one: whole seconds, then the rest. */
function moment(iso: string): [number, number] {
  const rest = /\.(\d+)/.exec(iso)?.[1] ?? '';
  return [Math.floor(Date.parse(iso) / 1000), Number(rest.padEnd(9, '0').slice(0, 9))];
}

function before(a: string, b: string): boolean {
  const [x, y] = [moment(a), moment(b)];
  return x[0] === y[0] ? x[1] < y[1] : x[0] < y[0];
}

/** What of an audit event a hold looks at. */
export interface HeldEvent {
  ts: string;
  username?: string | null;
  action: string;
  targetType?: string | null;
  targetName?: string | null;
}

/** What a user does with an API token is recorded as `name [token: label]`, and is theirs. */
const actedAs = (recorded: string | null | undefined, username: string) =>
  recorded === username || recorded?.startsWith(`${username} [token: `) === true;

/** Whether a hold keeps this event, decided as the server decides it. */
export function keeps(held: HoldRecords, event: HeldEvent, clusterId: string): boolean {
  if (held.from && before(event.ts, held.from)) return false;
  if (held.to && before(held.to, event.ts)) return false;
  if (held.clusterId && held.clusterId !== clusterId) return false;
  if (held.username && !actedAs(event.username, held.username)) return false;
  if (held.action && held.action !== event.action) return false;
  if (held.targetType && held.targetType !== event.targetType) return false;
  return !held.targetName || held.targetName === event.targetName;
}

/** The first moment of a day (`2026-03-01`) in the display zone. */
export function dayStart(day: string): string | undefined {
  return instantOfWallClock(`${day} 00:00:00`)?.toISOString();
}

/** The last moment of a day in the display zone; a hold includes its end, and records have microseconds. */
export function dayEnd(day: string): string | undefined {
  const next = new Date(`${day}T00:00:00Z`);
  if (Number.isNaN(next.getTime())) return undefined;
  next.setUTCDate(next.getUTCDate() + 1);
  const start = dayStart(next.toISOString().slice(0, 10));
  return start && new Date(Date.parse(start) - 1).toISOString().replace('999Z', '999999Z');
}

/** The day an instant falls on in the display zone. */
export const dayOf = (iso: string) => wallClockOf(new Date(iso)).slice(0, 10);

/** A bound as a day when it is the whole day's in the display zone, and to the minute otherwise. */
function boundText(iso: string, edge: '00:00:00' | '23:59:59'): string {
  const [day, time] = wallClockOf(new Date(iso)).split(' ');
  return time === edge ? day : `${day} ${time.slice(0, 5)}`;
}

/** The time a hold covers, in the display zone. Without an end it also keeps what is still to come. */
export function whenText({ from, to }: HoldRecords): string {
  const start = from ? boundText(from, '00:00:00') : undefined;
  const end = to ? boundText(to, '23:59:59') : undefined;
  if (start && end) return start === end ? start : `${start} to ${end}`;
  if (start) return `since ${start}, and all to come`;
  if (end) return `up to ${end}`;
  return 'of any time, and all to come';
}

/** The same with nothing left to guess: to the second, with the offset. */
export function exactText({ from, to }: HoldRecords): string {
  return `${from ? `From ${absoluteLabel(from)}` : 'From the first record'} ${to ? `to ${absoluteLabel(to)}` : 'on, with no end'}`;
}

/** Which records a hold covers, without their time. */
export function whatText(records: HoldRecords, clusterName?: string | null): string {
  const { username, action, targetType, targetName, clusterId } = records;
  const target = [targetType, targetName].filter(Boolean).join(' ');
  return [
    action ?? (username || target || clusterId ? 'Everything' : 'Every record'),
    username ? `by ${username}` : null,
    target ? `on ${target}` : null,
    clusterId ? `in ${clusterName ?? `the cluster ${clusterId.slice(-6)}`}` : null,
  ]
    .filter(Boolean)
    .join(' ');
}

/** A reason as a title: its first line, cut at a word. */
export function shortReason(reason: string, max = 90): string {
  const line = reason.trim().split('\n')[0].trim();
  if (line.length <= max) return line;
  const cut = line.slice(0, max);
  return `${cut.slice(0, Math.max(cut.lastIndexOf(' '), max / 2)).trimEnd()}…`;
}

const UNITS: Readonly<Record<string, string>> = { d: 'day', h: 'hour', m: 'minute' };

/**
 * `90d` as people say it, and a duration written in another way as it is; undefined when everything is kept for ever,
 * which only the missing cutoff says.
 */
export function keptFor({ retention, cutoff }: Pick<AuditRetention, 'retention' | 'cutoff'>): string | undefined {
  if (cutoff == null) return undefined;
  const parts = /^(\d+)([dhm])$/.exec(retention.trim());
  if (!parts) return retention.trim();
  const [, count, unit] = parts;
  return `${count} ${UNITS[unit]}${count === '1' ? '' : 's'}`;
}

/** Every month from the first to the last, those without a record too, so a gap reads as one. */
export function everyMonth<T extends { month: string }>(found: readonly T[]): { month: string; found?: T }[] {
  if (found.length === 0) return [];
  const byMonth = new Map(found.map((one) => [one.month, one]));
  const index = (month: string) => {
    const [year, number] = month.split('-').map(Number);
    return year * 12 + number - 1;
  };
  const all: { month: string; found?: T }[] = [];
  for (let at = index(found[0].month); at <= index(found[found.length - 1].month); at += 1) {
    const month = `${Math.floor(at / 12)}-${String((at % 12) + 1).padStart(2, '0')}`;
    all.push({ month, found: byMonth.get(month) });
  }
  return all;
}

const DAY_MS = 86_400_000;

export interface Axis {
  start: number;
  end: number;
  /** Where a moment stands, from 0 to 100. */
  at: (ms: number) => number;
}

/** One time axis for all holds: from the earliest bound of any to a little past now, where open ones run on. */
export function axisOf(holds: readonly Hold[], now: number, cutoff?: string | null): Axis {
  const bounds = holds.flatMap(({ records: { from, to } }) => [from, to]).filter((iso) => iso != null);
  const first = Math.min(now - 30 * DAY_MS, ...[...bounds, ...(cutoff ? [cutoff] : [])].map((iso) => Date.parse(iso)));
  const span = now - first;
  const start = first - span * 0.06;
  const end = now + span * 0.06;
  return { start, end, at: (ms) => Math.min(100, Math.max(0, ((ms - start) / (end - start)) * 100)) };
}

/** The hold's criteria as the address of the form carries them. */
export interface HoldSearch {
  clusterId?: string;
  user?: string;
  action?: string;
  targetType?: string;
  targetName?: string;
  from?: string;
  to?: string;
}

export function holdSearch(raw: Record<string, unknown>): HoldSearch {
  const found: HoldSearch = {};
  for (const key of ['clusterId', 'user', 'action', 'targetType', 'targetName'] as const) {
    if (typeof raw[key] === 'string' && raw[key]) found[key] = raw[key];
  }
  for (const key of ['from', 'to'] as const) {
    if (typeof raw[key] === 'string' && !Number.isNaN(Date.parse(raw[key]))) found[key] = raw[key];
  }
  return found;
}

export const records = (count: number, atLeast = false) =>
  `${atLeast ? 'at least ' : ''}${formatNumber(count)} ${count === 1 ? 'record' : 'records'}`;

export const sentence = (text: string) => text.charAt(0).toUpperCase() + text.slice(1);

/**
 * Whether nobody can say how many records a release deletes: the purge cannot run, or counting stopped before it found
 * one. A 0 is only certain when all were counted, or when everything is kept.
 */
export const lossUnknown = (preview: ReleasePreview) =>
  Boolean(preview.purgeRefused) || (preview.atLeast && preview.retention.cutoff != null && totals(preview).due === 0);

/** The records of every month together, by what becomes of them. */
export function totals({ months }: ReleasePreview) {
  const sum = (part: 'due' | 'undelivered' | 'later' | 'kept') => months.reduce((all, month) => all + month[part], 0);
  return { due: sum('due'), undelivered: sum('undelivered'), later: sum('later'), kept: sum('kept') };
}
