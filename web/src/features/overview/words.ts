import { absoluteLabel, clockLabel } from '../../kernel/time/time.ts';
import type { ActivityRow } from '../../ui/overview/ActivityList.tsx';
import type { AttentionRow } from '../../ui/overview/AttentionList.tsx';
import { attentionCounts, notesNotListed } from '../../ui/overview/attentionFact.ts';
import type { Figure } from '../../ui/overview/FigureBand.tsx';
import type { HealthSummaryProps } from '../../ui/overview/HealthSummary.tsx';
import type { OverviewLink, OverviewTone } from '../../ui/overview/links.ts';
import { unitWords } from '../../ui/graph/measureWords.ts';
import type {
  ClusterOverviewView,
  OverviewActivityItem,
  OverviewAttentionItem,
  OverviewFigure,
  OverviewHealth,
  OverviewSourceStatus,
  Rate,
} from './api.ts';

const VERDICT: Record<OverviewHealth['verdict'], { words: string; tone: OverviewTone }> = {
  HEALTHY: { words: 'Healthy', tone: 'neutral' },
  DEGRADED: { words: 'Degraded', tone: 'warning' },
  CRITICAL: { words: 'Critical', tone: 'danger' },
  UNKNOWN: { words: 'Unknown', tone: 'neutral' },
  UNREACHABLE: { words: 'Unreachable', tone: 'danger' },
  NOT_CONTACTED: { words: 'Not contacted yet', tone: 'neutral' },
};

/** A path relative to the cluster (it may carry a query) as an in-app link. */
export function clusterLink(clusterId: string, label: string, path: string): OverviewLink {
  const [pathname, query = ''] = path.split('?');
  const to = pathname.replace(/^\//, '');
  const search = Object.fromEntries(new URLSearchParams(query));
  return {
    label,
    to: to === '' ? `/clusters/${clusterId}` : `/clusters/${clusterId}/${to}`,
    ...(query ? { search } : {}),
  };
}

const plural = (count: number, one: string, many = `${one}s`) => (count === 1 ? one : many);

/**
 * The open items for the health card: their counts by severity, "None" only of a list every source answered, and
 * nothing of an incomplete list with nothing in it, so the card never claims a count it did not see.
 */
function attentionOf(attention?: { rows: readonly AttentionRow[]; more: number; complete: boolean }) {
  if (!attention) return null;
  const counts = attentionCounts(attention.rows, attention.more);
  if (counts.length > 0 || attention.complete) return counts;
  return null;
}

/**
 * The health card's props: the verdict in words, what the attention list adds up to, the facts, the notes and the one
 * next step. The attention fact is said only of a list every source answered or that already holds items, so the card
 * never claims a count it did not see.
 */
export function healthProps(
  clusterId: string,
  health: OverviewHealth,
  attention?: { rows: readonly AttentionRow[]; more: number; complete: boolean },
): HealthSummaryProps {
  const verdict = VERDICT[health.verdict];
  const facts = [`${health.nodes.answered} of ${health.nodes.total} ${plural(health.nodes.total, 'node')} answered`];
  if (health.since && health.verdict !== 'HEALTHY') {
    const first = health.sinceKind === 'FIRST_SEEN' ? ' (first seen)' : '';
    facts.push(`${verdict.words.toLowerCase()} since ${clockLabel(health.since)}${first}`);
  }
  if (health.verdict === 'UNREACHABLE' && health.lastSeenAt) {
    facts.push(`last answered ${clockLabel(health.lastSeenAt)}`);
  }
  let freshness: string | null = null;
  if (health.freshness?.state === 'STALE') freshness = `Figures last read ${clockLabel(health.freshness.asOf)}.`;
  if (health.freshness?.state === 'UNAVAILABLE') freshness = health.freshness.reason ?? 'Figures could not be read.';
  return {
    verdict: verdict.words,
    verdictLabel: 'Cluster',
    tone: verdict.tone,
    attention: attentionOf(attention),
    facts,
    notes: attention ? notesNotListed(health.notes, attention.rows) : health.notes,
    notesMore: health.notesTruncated > 0 ? health.notesTruncated : undefined,
    freshness,
    action: health.action ? clusterLink(clusterId, health.action.label, health.action.path) : null,
  };
}

/** What a section could not include, one sentence each: a withheld source says it is not shown, a failed one says why. */
export function sourceNotes(sources: readonly OverviewSourceStatus[]): string[] {
  return sources.flatMap((source) => {
    if (source.state === 'OK') return [];
    const reason = source.reason ?? `${source.label} could not be read.`;
    return [source.state === 'WITHHELD' ? `Not shown: ${reason}` : reason];
  });
}

const SEVERITY = { CRITICAL: 'critical', WARNING: 'warning', INFO: 'info' } as const;

function sinceWords(item: OverviewAttentionItem): string | null {
  if (!item.since) return null;
  return `${item.sinceKind === 'FIRST_SEEN' ? 'first seen' : 'since'} ${clockLabel(item.since)}`;
}

export function attentionRows(clusterId: string, items: readonly OverviewAttentionItem[]): AttentionRow[] {
  return items.map((item) => ({
    id: item.id,
    severity: SEVERITY[item.severity],
    subject: item.subject,
    source: item.sourceLabel,
    words: item.words,
    since: sinceWords(item),
    open: item.path ? clusterLink(clusterId, 'Open', item.path) : null,
  }));
}

const COUNT = new Intl.NumberFormat('en-US', { maximumFractionDigits: 1 });
const FIGURE_STATE = {
  EXACT: 'exact',
  ESTIMATE: 'estimate',
  NOT_REPORTED: 'not-reported',
  WITHHELD: 'withheld',
  UNAVAILABLE: 'unavailable',
} as const;
const FIGURE_TONE = { OK: 'ok', WARN: 'warn', DANGER: 'danger', UNKNOWN: undefined } as const;

/** A figure's value in the words of its unit; null when the figure is not known. */
function valueWords(figure: OverviewFigure): string | null {
  if (figure.value === null || figure.value === undefined) return null;
  switch (figure.unit) {
    case 'BYTES':
      return unitWords('bytes', figure.value);
    case 'RATIO':
      return unitWords('ratio', figure.value);
    case 'SECONDS':
      return unitWords('seconds', figure.value);
    case 'RECORDS':
      return unitWords('records', figure.value);
    default:
      return figure.of === null || figure.of === undefined
        ? COUNT.format(figure.value)
        : `${COUNT.format(figure.value)} of ${COUNT.format(figure.of)}`;
  }
}

const UNIT_SUFFIX: Partial<Record<OverviewFigure['unit'], string>> = { PER_SECOND: 'msg/s' };

/** The window a rate covers, in words: "last hour", "last 30 minutes". */
function windowWords(seconds: number): string {
  if (seconds === 3600) return 'last hour';
  if (seconds % 3600 === 0) return `last ${seconds / 3600} hours`;
  return `last ${Math.round(seconds / 60)} minutes`;
}

/**
 * The rate's buckets placed on the window's grid: a bucket with no sample is a gap, never zero. The description says
 * the latest value, the direction and how many intervals are missing, because a line alone says none of it.
 */
export function rateSpark(
  rate: Rate,
  asOf: string,
): { values: (number | null)[]; description: string; readouts?: string[] } | null {
  if (rate.state !== 'OK' || rate.points.length === 0 || rate.stepSeconds <= 0) return null;
  const slots = Math.max(1, Math.round(rate.windowSeconds / rate.stepSeconds));
  const end = Date.parse(asOf);
  const start = end - rate.windowSeconds * 1000;
  const values: (number | null)[] = Array.from({ length: slots }, () => null);
  for (const point of rate.points) {
    const slot = Math.min(
      slots - 1,
      Math.max(0, Math.floor((Date.parse(point.ts) - start) / (rate.stepSeconds * 1000))),
    );
    values[slot] = point.value;
  }
  const known = values.filter((value): value is number => value !== null);
  if (known.length < 2) return { values, description: '' };
  const latest = known[known.length - 1];
  const first = known[0];
  const direction = latest > first * 1.1 ? 'rising' : latest < first * 0.9 ? 'falling' : 'steady';
  const missing = values.length - known.length;
  const gaps = missing > 0 ? ` ${missing} of ${values.length} intervals have no sample.` : '';
  const readouts = values.map((value, slot) => {
    const at = clockLabel(start + (slot + 1) * rate.stepSeconds * 1000);
    return value === null ? `${at} · no sample` : `${at} · ${COUNT.format(value)} msg/s`;
  });
  return {
    values,
    readouts,
    description: `Messages added, ${windowWords(rate.windowSeconds)}: now ${COUNT.format(latest)} messages per second, ${direction}.${gaps}`,
  };
}

export function figureProps(clusterId: string, figure: OverviewFigure, extra?: Partial<Figure>): Figure {
  const state = FIGURE_STATE[figure.accuracy];
  const known = state === 'exact' || state === 'estimate';
  const value = known ? valueWords(figure) : null;
  return {
    key: figure.key,
    label: figure.label,
    value,
    unit: value !== null ? UNIT_SUFFIX[figure.unit] : undefined,
    atLeast: figure.atLeast,
    state,
    reason: figure.reason ?? null,
    tone: FIGURE_TONE[figure.tone],
    link: figure.path ? clusterLink(clusterId, figure.label, figure.path) : null,
    ...extra,
  };
}

/** The seven shared figures, the rate carrying its trend, then the system's own. */
export function sharedFigures(overview: ClusterOverviewView): Figure[] {
  const { clusterId, asOf, figures } = overview;
  const spark = rateSpark(figures.rate, asOf);
  return figures.shared.map((figure) =>
    figure.key === 'rate'
      ? figureProps(clusterId, figure, {
          spark: spark ?? undefined,
          detail: spark ? windowWords(figures.rate.windowSeconds) : undefined,
        })
      : figureProps(clusterId, figure),
  );
}

export const systemFigures = (overview: ClusterOverviewView): Figure[] =>
  overview.figures.system.map((figure) => figureProps(overview.clusterId, figure));

const KIND = {
  CHANGE: 'Change',
  ALERT_FIRED: 'Alert fired',
  ALERT_RESOLVED: 'Alert resolved',
  BROKER_EVENT: 'Broker event',
} as const;

const OUTCOME = {
  FAILED: { words: 'Failed', tone: 'danger' },
  PARTIAL: { words: 'Partly done', tone: 'warning' },
  PENDING: { words: 'Pending', tone: 'neutral' },
} as const;

export function activityRows(clusterId: string, items: readonly OverviewActivityItem[]): ActivityRow[] {
  return items.map((item) => ({
    id: item.id,
    at: clockLabel(item.at),
    atTitle: absoluteLabel(item.at),
    kind: KIND[item.kind],
    words: item.words,
    actor: item.actor ?? null,
    // Success is the usual end of a change: only another outcome is worth a word in the row.
    outcome: item.outcome && item.outcome !== 'SUCCEEDED' ? OUTCOME[item.outcome] : null,
    open: item.path ? clusterLink(clusterId, 'Open', item.path) : null,
  }));
}

/** Where the whole history of each source that answered is read. */
export function activityLinks(clusterId: string, sources: readonly OverviewSourceStatus[]): OverviewLink[] {
  const where: Record<string, { label: string; path: string }> = {
    changes: { label: 'All changes in Audit', path: 'audit' },
    events: { label: 'All broker events', path: 'events' },
    alerts: { label: 'Alert history', path: 'alerts' },
  };
  return sources.flatMap((source) => {
    const target = where[source.id];
    return source.state === 'OK' && target ? [clusterLink(clusterId, target.label, target.path)] : [];
  });
}
