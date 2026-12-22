import { clockLabel } from '../../kernel/time/time.ts';
import type { AttentionRow } from '../../ui/overview/AttentionList.tsx';
import type { Figure } from '../../ui/overview/FigureBand.tsx';
import type { OverviewLink } from '../../ui/overview/links.ts';
import { unitWords } from '../../ui/graph/measureWords.ts';
import type { ClusterOverviewView, OverviewAttentionItem, OverviewFigure, OverviewSourceStatus } from './api.ts';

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

function figureProps(clusterId: string, figure: OverviewFigure): Figure {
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
  };
}

/** The figures every system has. */
export const sharedFigures = (overview: ClusterOverviewView): Figure[] =>
  overview.figures.shared.map((figure) => figureProps(overview.clusterId, figure));

export const systemFigures = (overview: ClusterOverviewView): Figure[] =>
  overview.figures.system.map((figure) => figureProps(overview.clusterId, figure));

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
