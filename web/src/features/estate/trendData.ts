import { bucketGrid } from '../../kernel/metrics/axis.ts';
import type { EstateMetricSeries, EstateSeries, EstateSeriesPoint } from './api.ts';

/**
 * The server's names for the three estate series: the cluster metrics' own names, which the API lists as the
 * metric's allowed values, so a name the server does not send is a type error here.
 */
export const ADDED: EstateMetricSeries['metric'] = 'openbroker.enqueued';
export const ACKED: EstateMetricSeries['metric'] = 'openbroker.acknowledged';
export const BACKLOG: EstateMetricSeries['metric'] = 'openbroker.backlog';

/** One row per bucket of the window; `null` where a series has no value, so its line breaks there. */
export type TrendRow = { ts: number } & Record<string, number | null>;

export const find = (series: EstateSeries, metric: string): EstateMetricSeries | undefined =>
  series.metrics.find((m) => m.metric === metric);

/** The grid every series of one response is drawn on: its buckets from `from` to `to`, as the server bins them. */
export function seriesGrid(series: EstateSeries): number[] {
  return bucketGrid(Date.parse(series.from), Date.parse(series.to), series.stepSeconds);
}

/**
 * The series laid on one shared grid. Every named series has a value or `null` in every slot, so a missing bucket is a
 * gap in its line and never a zero.
 */
export function gridRows(grid: number[], named: Array<{ name: string; points: EstateSeriesPoint[] }>): TrendRow[] {
  const byName = named.map(({ name, points }) => ({
    name,
    values: new Map(points.map((p) => [Date.parse(p.ts), p.value] as const)),
  }));
  return grid.map((ts) => {
    const row: TrendRow = { ts };
    for (const { name, values } of byName) row[name] = values.get(ts) ?? null;
    return row;
  });
}

/** How many of the clusters a series leaves out are named; the rest are counted. */
const NAMED = 8;

/** The clusters a series leaves out, by name and with the reason of each; null when it has them all. */
export function leftOutWords(metric: EstateMetricSeries): string | null {
  const total = metric.leftOut.length + metric.leftOutTruncated;
  if (total === 0) return null;
  const named = metric.leftOut.slice(0, NAMED).map((l) => `${l.cluster.name}: ${l.reason.replace(/\.$/, '')}.`);
  const more = total - named.length;
  return [`Left out: ${total}.`, ...named, more > 0 ? `And ${more} more.` : ''].filter(Boolean).join(' ');
}

/** How many clusters a series covers: the ones considered, less the ones left out. */
export const includedClusters = (series: EstateSeries, metric: EstateMetricSeries) =>
  Math.max(0, series.clusters - metric.leftOut.length - metric.leftOutTruncated);
