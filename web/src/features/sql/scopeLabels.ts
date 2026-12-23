import { useLocalStorage } from '@mantine/hooks';

import { displayZone, useDisplayZone } from '../../kernel/time/timezone.ts';
import type { SearchClusterRef, SearchPlan, SearchSystem } from './api.ts';

/** The words for a system, as the scope list and the cluster strip say them. */
export const SYSTEM_WORD: Record<SearchSystem, string> = {
  kafka: 'Kafka',
  artemis: 'Artemis',
  activemq: 'ActiveMQ',
  rabbitmq: 'RabbitMQ',
};

/** The browser-storage key of the zone the time pickers and the absolute label show (design 2.3). */
export const SEARCH_TZ_KEY = 'as:search-tz';

export type SearchZone = 'utc' | 'local';

function parseZone(raw: string | undefined): SearchZone {
  try {
    return JSON.parse(raw ?? 'null') === 'utc' ? 'utc' : 'local';
  } catch {
    return 'local';
  }
}

/**
 * The zone times are shown in; the query text always carries UTC. The display zone of every other page, unless this
 * browser chose UTC here.
 */
export function useSearchZone(): [SearchZone, (zone: SearchZone) => void] {
  // Read so that the page is painted again when the display zone changes.
  useDisplayZone();
  const [zone, setZone] = useLocalStorage<SearchZone>({
    key: SEARCH_TZ_KEY,
    defaultValue: 'local',
    getInitialValueInEffect: false,
    deserialize: parseZone,
  });
  return [zone, setZone];
}

/** The zone as `Intl` takes it. A display zone this browser does not know is read as UTC, as elsewhere. */
export function timeZoneOf(zone: SearchZone): string {
  if (zone === 'utc') return 'UTC';
  try {
    return new Intl.DateTimeFormat('en-GB', { timeZone: displayZone() }).resolvedOptions().timeZone;
  } catch {
    return 'UTC';
  }
}

/** The short name of the display zone, such as "CET". */
export function localZoneAbbreviation(): string {
  const part = new Intl.DateTimeFormat('en-GB', { timeZone: timeZoneOf('local'), timeZoneName: 'short' })
    .formatToParts(new Date())
    .find((p) => p.type === 'timeZoneName');
  return part?.value ?? 'local';
}

export function zoneName(zone: SearchZone): string {
  return zone === 'utc' ? 'UTC' : localZoneAbbreviation();
}

function dayPart(date: Date, zone: SearchZone): string {
  return new Intl.DateTimeFormat('en-GB', {
    day: 'numeric',
    month: 'short',
    timeZone: timeZoneOf(zone),
  }).format(date);
}

function clockPart(date: Date, zone: SearchZone): string {
  return new Intl.DateTimeFormat('en-GB', {
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
    timeZone: timeZoneOf(zone),
  }).format(date);
}

/** "19 Dec 10:00 – 11:30 UTC", or with both days when the range crosses midnight. */
export function formatAbsoluteRange(from: string, to: string, zone: SearchZone): string {
  const start = new Date(from);
  const end = new Date(to);
  const startDay = dayPart(start, zone);
  const endDay = dayPart(end, zone);
  const head = `${startDay} ${clockPart(start, zone)}`;
  const tail = startDay === endDay ? clockPart(end, zone) : `${endDay} ${clockPart(end, zone)}`;
  return `${head} – ${tail} ${zoneName(zone)}`;
}

const UNKNOWN_SCOPE = 'Unknown: query invalid';

/** Whether the plan is for text that did not parse, so it says nothing about clusters or time. */
export function unparsed(plan: SearchPlan): boolean {
  return plan.verdict === 'INVALID' && plan.clauses === null;
}

/** The label of the clusters trigger, from the plan's scope. */
export function clustersLabel(plan: SearchPlan): string {
  // A query that does not parse has no scope: its zero clusters are "unknown", not "none".
  if (unparsed(plan)) return UNKNOWN_SCOPE;
  const { scope } = plan;
  if (scope.kind === 'CUSTOM') return 'Custom (set in query)';
  if (scope.kind === 'ALL') {
    const n = scope.searched.length;
    // A scope the viewer cannot read in full says so on the trigger itself, not only in the popover.
    const hidden = scope.notReadable.length;
    if (hidden > 0) return `All readable (${n} of ${n + hidden})`;
    // "All 1 cluster" reads as a slip: one readable cluster is still every cluster, and the popover names it.
    return n === 1 ? 'All clusters' : `All ${n} clusters`;
  }
  const names = scope.searched.map((c) => c.name);
  if (names.length === 0) return 'No cluster you can read';
  if (names.length <= 2) return names.join(', ');
  return `${names.slice(0, 2).join(', ')} +${names.length - 2}`;
}

/** The words of a relative window the server wrote as an ISO duration ("PT1H" is "1 hour"); other text is kept as it is. */
export function relativeInterval(relative: string | null | undefined): string | null {
  if (!relative) return null;
  const match = /^P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?)?$/.exec(relative);
  if (!match || relative === 'P' || relative.endsWith('T')) return relative;
  const [, d, h, m, s] = match;
  const minutes = Number(d ?? 0) * 1440 + Number(h ?? 0) * 60 + Number(m ?? 0);
  const unit = (n: number, word: string) => `${n} ${word}${n === 1 ? '' : 's'}`;
  if (s && minutes === 0) return unit(Number(s), 'second');
  if (minutes >= 2880 && minutes % 1440 === 0) return unit(minutes / 1440, 'day');
  if (minutes % 60 === 0) return unit(minutes / 60, 'hour');
  return unit(minutes, 'minute');
}

/** The label of the time trigger, from the plan's time window. */
export function timeLabel(plan: SearchPlan, zone: SearchZone): string {
  if (unparsed(plan)) return UNKNOWN_SCOPE;
  const { time } = plan;
  switch (time.kind) {
    case 'NONE':
      return 'Any time';
    case 'RELATIVE':
      return `Last ${relativeInterval(time.relative) ?? 'window'}`;
    case 'ABSOLUTE':
      return time.from && time.to ? formatAbsoluteRange(time.from, time.to, zone) : 'Custom (set in query)';
    case 'CUSTOM':
      return 'Custom (set in query)';
  }
}

/** The visible clusters the plan neither searches nor refuses for permission: readable, but they cannot browse or capture. */
export function leftOutClusters(plan: SearchPlan, visible: readonly SearchClusterRef[]): SearchClusterRef[] {
  // The plan reports a count only. With no cluster clause the difference names them; under a list it cannot.
  if (plan.scope.kind !== 'ALL') return [];
  const named = new Set([...plan.scope.searched, ...plan.scope.notReadable].map((c) => c.id));
  const rest = visible.filter((c) => !named.has(c.id));
  return rest.length === plan.scope.leftOut ? rest : [];
}
