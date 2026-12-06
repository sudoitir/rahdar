import { bucketGrid } from '../../kernel/metrics/axis.ts';
import type { MetricRange } from '../../kernel/time/ranges.ts';
import { change } from './figures.ts';
import type { EstateLeftOut, EstateMetricSeries, EstateSeries, EstateSeriesPoint } from './api.ts';

/**
 * The server's names for the three estate series: the cluster metrics' own names, which the API lists as the
 * metric's allowed values, so a name the server does not send is a type error here.
 */
export const ADDED: EstateMetricSeries['metric'] = 'openbroker.enqueued';
export const ACKED: EstateMetricSeries['metric'] = 'openbroker.acknowledged';
export const BACKLOG: EstateMetricSeries['metric'] = 'openbroker.backlog';

/** One row per bucket of the window; `null` where a series has no value, so its line breaks there. */
export type TrendRow = { ts: number } & Record<string, number | null>;

const WINDOW_WORDS: Record<MetricRange, string> = {
  '15m': '15 minutes',
  '1h': 'hour',
  '6h': '6 hours',
  '24h': '24 hours',
  '7d': '7 days',
};

/** "previous 1h": what the dashed line is called in the legend and in the comparison. */
export const previousLabel = (range: MetricRange) => `previous ${range}`;

export const windowWords = (range: MetricRange) => WINDOW_WORDS[range];

export const find = (series: EstateSeries, metric: string): EstateMetricSeries | undefined =>
  series.metrics.find((m) => m.metric === metric);

/** The grid every series of one response is drawn on: its buckets from `from` to `to`, as the server bins them. */
export function seriesGrid(series: EstateSeries): number[] {
  return bucketGrid(Date.parse(series.from), Date.parse(series.to), series.stepSeconds);
}

/**
 * The series laid on one shared grid. Every named series has a value or `null` in every slot, so its length equals
 * the grid's and the crosshair, which syncs by index, points at the same instant in every chart. `shiftMs` moves a
 * series later, to draw the previous window over the current one.
 */
export function gridRows(
  grid: number[],
  named: Array<{ name: string; points: EstateSeriesPoint[]; shiftMs?: number }>,
): TrendRow[] {
  const byName = named.map(({ name, points, shiftMs = 0 }) => ({
    name,
    values: new Map(points.map((p) => [Date.parse(p.ts) + shiftMs, p.value] as const)),
  }));
  return grid.map((ts) => {
    const row: TrendRow = { ts };
    for (const { name, values } of byName) row[name] = values.get(ts) ?? null;
    return row;
  });
}

/** Stretches of the grid with no value, as [first, last] instants, for the shaded "no samples" areas. */
export function gaps(rows: TrendRow[], name: string, stepMs: number, limit = 10): Array<[number, number]> {
  const out: Array<[number, number]> = [];
  let start = -1;
  rows.forEach((row, i) => {
    const missing = row[name] === null;
    if (missing && start < 0) start = i;
    if ((!missing || i === rows.length - 1) && start >= 0) {
      const end = missing ? i : i - 1;
      out.push([rows[start].ts - (start > 0 ? stepMs : 0), rows[end].ts + (end < rows.length - 1 ? stepMs : 0)]);
      start = -1;
    }
  });
  return out.slice(0, limit);
}

/** The newest value of a series, or null when it has none. */
export const newest = (points: EstateSeriesPoint[]): number | null => points.at(-1)?.value ?? null;

/** Both windows must be this well sampled before they are compared. */
export const MIN_COVERAGE = 0.8;

/**
 * "up 18% vs previous 1h", only when both windows are covered; otherwise the sentence that says why there is no
 * comparison. The comparison is the newest bucket against the one a window earlier.
 */
export function comparison(
  metric: EstateMetricSeries,
  range: MetricRange,
): { phrase: string; text: string } | { phrase: null; text: string } {
  const covered = metric.coverage >= MIN_COVERAGE && metric.previousCoverage >= MIN_COVERAGE;
  const now = newest(metric.total);
  const before = newest(metric.previous);
  if (!covered || now === null || before === null || before === 0) {
    return { phrase: null, text: `No comparison: the previous ${windowWords(range)} is not fully sampled` };
  }
  const phrase = change((now - before) / before);
  return { phrase, text: `${phrase} vs ${previousLabel(range)}` };
}

/** Left-out clusters by cause, in the words the note and its disclosure use. */
export function leftOutSummary(metric: EstateMetricSeries): string | null {
  const total = metric.leftOut.length + metric.leftOutTruncated;
  if (total === 0) return null;
  const counts = new Map<EstateLeftOut['cause'], number>();
  for (const l of metric.leftOut) counts.set(l.cause, (counts.get(l.cause) ?? 0) + 1);
  const unlisted = metric.leftOutTruncated > 0 ? `, ${metric.leftOutTruncated} more not listed` : '';
  const words: Record<EstateLeftOut['cause'], string> = {
    WITHHELD: 'withheld (you read only some of their subscriptions)',
    NOT_REPORTED: 'not reported by their system',
    NO_SAMPLES: 'with no samples in this window',
    UNREADABLE: 'that could not be read',
    BEYOND_LIMIT: 'beyond the 200 considered',
  };
  const parts = [...counts].map(([cause, n]) => `${n} ${words[cause]}`);
  return `${total} ${total === 1 ? 'cluster' : 'clusters'} left out: ${parts.join(', ')}${unlisted}`;
}

/** How many clusters a series covers: the ones considered, less the ones left out. */
export const includedClusters = (series: EstateSeries, metric: EstateMetricSeries) =>
  Math.max(0, series.clusters - metric.leftOut.length - metric.leftOutTruncated);
