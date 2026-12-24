import { absoluteLabel, serverNow } from './time.ts';
import { instantOfWallClock } from './timezone.ts';
import { METRIC_RANGES, RANGE_SPEC, type MetricRange } from './ranges.ts';

/**
 * The time an operator is looking at: a relative range that moves with the clock, or two instants that do not. The
 * address owns it (`range`, or `from` and `to`). It also follows the operator: a page that takes a time and is opened
 * without one gets the window last looked at in this tab ({@link carriesWindow}), so fourteen minutes picked on a chart
 * are the same fourteen minutes in the events, the audit log and the alert history.
 */
export interface TimeWindow {
  range?: MetricRange;
  from?: string;
  to?: string;
}

const KEYS = ['range', 'from', 'to'] as const;
const STORE = 'as:window';

const isInstant = (value: unknown): value is string => typeof value === 'string' && !Number.isNaN(Date.parse(value));

/** The window a search names, or undefined when it names none that can be used. Two instants win over a range. */
export function readWindow(raw: Readonly<Record<string, unknown>>): TimeWindow | undefined {
  const from = isInstant(raw.from) ? raw.from : undefined;
  const to = isInstant(raw.to) ? raw.to : undefined;
  if (from || to) {
    if (from && to && Date.parse(to) <= Date.parse(from)) return undefined;
    return { ...(from && { from }), ...(to && { to }) };
  }
  const range = METRIC_RANGES.find((r) => r === raw.range);
  return range && { range };
}

/** The search without its window. */
export function withoutWindow(search: Readonly<Record<string, unknown>>): Record<string, unknown> {
  return Object.fromEntries(Object.entries(search).filter(([key]) => !(KEYS as readonly string[]).includes(key)));
}

/** The window last looked at in this tab. */
export function carriedWindow(): TimeWindow | undefined {
  try {
    const raw = globalThis.sessionStorage.getItem(STORE);
    return raw ? readWindow(JSON.parse(raw) as Record<string, unknown>) : undefined;
  } catch {
    // Storage refused, or not ours to read: every page keeps its own default.
    return undefined;
  }
}

/** Remembers the window for the next page that takes a time; undefined forgets it. */
export function carryWindow(window: TimeWindow | undefined): void {
  try {
    if (window) globalThis.sessionStorage.setItem(STORE, JSON.stringify(window));
    else globalThis.sessionStorage.removeItem(STORE);
  } catch {
    // Storage refused: the window stays on the page that shows it.
  }
}

type Search = Record<string, unknown>;

/**
 * For a route's `search.middlewares`: every way of opening the page (the sidebar, the palette, a shortcut, a link)
 * brings the window last looked at, unless the address names one. `relative` is for a page that cannot show two instants;
 * `when` for one that takes a time in only some of its tabs.
 */
export function carriesWindow({
  relative = false,
  when,
}: { relative?: boolean; when?: (search: Search) => boolean } = {}) {
  return <S extends object>({ search, next }: { search: S; next: (search: S) => S }): S => {
    const result = next(search);
    const named = result as Search;
    if ((when && !when(named)) || KEYS.some((key) => named[key] !== undefined)) return result;
    const carried = carriedWindow();
    if (!carried || (relative && !carried.range)) return result;
    return { ...result, ...carried };
  };
}

/** The narrowest range at least this wide: what an axis over two instants takes its tick format from. */
export function rangeOfWidth(ms: number): MetricRange {
  return METRIC_RANGES.find((r) => RANGE_SPEC[r].windowMs >= ms) ?? '13mo';
}

export const RANGE_WORDS: Record<MetricRange, string> = {
  '15m': 'Last 15 minutes',
  '1h': 'Last hour',
  '6h': 'Last 6 hours',
  '24h': 'Last 24 hours',
  '7d': 'Last 7 days',
  '30d': 'Last 30 days',
  '90d': 'Last 90 days',
  '13mo': 'Last 13 months',
};

/** An instant as short as it stays unambiguous: no seconds when they are zero, no date when it is `besides`'s. */
function moment(iso: string, besides: string): string {
  const [date, clock] = absoluteLabel(iso).replace('Z', '').split(' ');
  const time = clock.endsWith(':00') ? clock.slice(0, 5) : clock;
  return date === besides ? time : `${date} ${time}`;
}

/** A window in words, in the display zone; a view that shows it subscribes with `useDisplayZone()`. */
export function windowLabel(window: TimeWindow | undefined, now = serverNow()): string {
  if (!window) return 'Any time';
  if (window.range) return RANGE_WORDS[window.range];
  const today = absoluteLabel(now).slice(0, 10);
  const { from, to } = window;
  if (from && to) return `${moment(from, today)} to ${moment(to, absoluteLabel(from).slice(0, 10))}`;
  return from ? `Since ${moment(from, today)}` : `Before ${moment(to!, today)}`;
}

/**
 * What an operator typed or pasted as a time: `2026-12-24 14:00` or `14:00` today, in the display zone; an ISO instant
 * with its offset; or the epoch milliseconds a broker prints. Null when it is none of these.
 */
export function parseMoment(text: string, now = serverNow()): string | null {
  const typed = text.trim();
  if (/^\d{13}$/.test(typed)) return new Date(Number(typed)).toISOString();
  if (/^\d{4}-\d{2}-\d{2}T.*(Z|[+-]\d{2}:?\d{2})$/i.test(typed)) {
    return Number.isNaN(Date.parse(typed)) ? null : new Date(typed).toISOString();
  }
  const clock = /^(\d{1,2})(:\d{2}(?::\d{2})?)$/.exec(typed);
  const [date, time = '00:00', ...rest] = clock
    ? [absoluteLabel(now).slice(0, 10), clock[1].padStart(2, '0') + clock[2]]
    : typed.split(/[ T]+/);
  if (rest.length > 0 || !/^\d{4}-\d{2}-\d{2}$/.test(date) || !/^\d{2}:\d{2}(:\d{2})?$/.test(time)) return null;
  return instantOfWallClock(`${date} ${time}`)?.toISOString() ?? null;
}
