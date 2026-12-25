import dayjs from 'dayjs';
import timezonePlugin from 'dayjs/plugin/timezone';
import utcPlugin from 'dayjs/plugin/utc';

import type { components } from '../api/schema.d.ts';
import { displayZone } from '../time/timezone.ts';
import { rangeSpec, type MetricRange } from '../time/ranges.ts';
import { formatCompact, formatNumber, formatTenths } from '../../ui/number.ts';

type MetricSeries = components['schemas']['MetricSeries'];

// Both plugins, and `utc` first: dayjs's `timezone` is built on top of it.
dayjs.extend(utcPlugin);
dayjs.extend(timezonePlugin);

/**
 * Format an instant in the operator's chosen zone.
 *
 * Bare `dayjs(ms).format(...)` renders in the browser's zone, which used to leave
 * the charts and the tables disagreeing on every deployment where the two differed
 * — the axis in local time, every table in UTC, and nothing saying so. Everything
 * that renders a metric timestamp goes through here.
 */
export function formatInZone(ms: number, pattern: string): string {
  try {
    return dayjs(ms).tz(displayZone()).format(pattern);
  } catch {
    return dayjs(ms).utc().format(pattern);
  }
}

/**
 * The one place the metric charts agree about time (ADR-0055).
 *
 * Every chart plots epoch milliseconds on a numeric axis with a time scale, so a
 * sample's horizontal position is a function of *when* it was taken rather than
 * of where it sits in the returned array. That is what makes a stretch with no
 * samples render as proportional empty space: on the category axis this replaced,
 * a bucket the server omitted did not exist, and the two points either side of a
 * scrape outage were drawn adjacent — the `metrics` capability requires a visible
 * gap there, and the axis was why it never appeared.
 *
 * Tick format and the tooltip's label come from here too, so the synchronised
 * crosshair reads identically in every panel.
 */

/** Tick label format per range. Fifteen minutes and seven days are not the same axis. */
const TICK_FORMAT: Record<MetricRange, string> = {
  '15m': 'HH:mm:ss',
  '1h': 'HH:mm',
  '6h': 'HH:mm',
  '24h': 'ddd HH:mm',
  '7d': 'MMM D',
  '30d': 'MMM D',
  '90d': 'MMM D',
  '13mo': 'MMM YYYY',
};

/** The tooltip is read deliberately, so it always carries the date as well. */
const TOOLTIP_FORMAT: Record<MetricRange, string> = {
  '15m': 'MMM D HH:mm:ss',
  '1h': 'MMM D HH:mm',
  '6h': 'MMM D HH:mm',
  '24h': 'MMM D HH:mm',
  '7d': 'MMM D HH:mm',
  '30d': 'MMM D HH:mm',
  '90d': 'MMM D HH:mm',
  '13mo': 'MMM D YYYY',
};

export function tickFormatter(range: MetricRange): (ms: number) => string {
  const format = TICK_FORMAT[range] ?? TICK_FORMAT['1h'];
  return (ms) => formatInZone(ms, format);
}

export function labelFormatter(range: MetricRange): (ms: number) => string {
  const format = TOOLTIP_FORMAT[range] ?? TOOLTIP_FORMAT['1h'];
  return (ms) => formatInZone(ms, format);
}

/**
 * Props for the recharts `XAxis` behind every metric chart.
 *
 * `type: 'number'` with `scale: 'time'` is the whole decision. The explicit
 * `[from, to]` domain — rather than `['dataMin', 'dataMax']` — keeps the plotted
 * width equal to the *requested* window, so a series that stops halfway through
 * the range renders as a chart that is half empty rather than one that silently
 * rescales to whatever data survived.
 */
export function timeAxisProps(range: MetricRange, from: number, to: number) {
  return {
    type: 'number' as const,
    scale: 'time' as const,
    domain: [from, to] as [number, number],
    tickFormatter: tickFormatter(range),
    minTickGap: 48,
    stroke: 'var(--as-chart-axis)',
  };
}

/**
 * `integral` is for a metric that only ever takes whole values — a consumer
 * count. Without it recharts picks fractional ticks for a small domain, and the
 * integer formatter renders every one of them as the same "0": an axis of five
 * identical labels beside bars of visibly different heights.
 */
export function yAxisProps(options: { integral?: boolean; tickFormat?: 'compact' } = {}) {
  return {
    stroke: 'var(--as-chart-axis)',
    width: 56,
    ...(options.integral ? { allowDecimals: false } : {}),
    // A compact axis carries no unit and no "≈": the unit is a caption above the plot, and the tooltip and the
    // window table keep the full figure. Five ticks, from zero, with room above the top one.
    ...(options.tickFormat === 'compact'
      ? {
          width: 48,
          tickCount: 5,
          domain: [0, 'auto'] as [number, 'auto'],
          padding: { top: 12, bottom: 0 },
          tickFormatter: formatCount,
        }
      : {}),
  };
}

/** Faint solid lines across the plot at the value ticks only (the charts set `gridAxis="x"`): no vertical rules. */
export function gridProps() {
  return { stroke: 'var(--as-chart-grid)', strokeDasharray: '0' };
}

/** Bucket boundaries a series is expected to cover, used to size the empty case. */
export function bucketCount(range: MetricRange): number {
  const spec = rangeSpec(range);
  return Math.round(spec.windowMs / spec.stepMs);
}

/**
 * The bucket instants a window of `stepSeconds` buckets holds: every multiple of the step from `from` (inclusive)
 * to `to` (exclusive), the way the server bins them. A bucket nobody has a sample for is still a slot here.
 */
export function bucketGrid(from: number, to: number, stepSeconds: number): number[] {
  const stepMs = stepSeconds * 1_000;
  if (!(stepMs > 0) || !(to > from)) return [];
  const grid: number[] = [];
  for (let ts = Math.ceil(from / stepMs) * stepMs; ts < to; ts += stepMs) grid.push(ts);
  return grid;
}

/** `PT1M`, `PT1H30M`, `PT24H`: a bucket's width as the server writes it, in seconds. */
export function secondsOf(step: string): number {
  const [, days, hours, minutes, seconds] =
    /^P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?)?$/.exec(step) ?? [];
  return Number(days ?? 0) * 86_400 + Number(hours ?? 0) * 3_600 + Number(minutes ?? 0) * 60 + Number(seconds ?? 0);
}

/** The grid of a live range over its window, at the bucket width the range asks for. */
export function rangeGrid(range: MetricRange, from: number, to: number): number[] {
  return bucketGrid(from, to, rangeSpec(range).stepMs / 1_000);
}

/**
 * Merge any number of series onto one row per timestamp, keyed by epoch ms.
 *
 * Series are merged by timestamp rather than by index because a metric with no
 * samples in a bucket is simply omitted from its series, so two series over the
 * same window can carry different bucket sets. Zipping them by position would
 * silently pair a value with the wrong instant.
 *
 * With `fill` (a {@link bucketGrid}) every slot of the window gets a row, empty where no series has a value, so a
 * bucket missing from every series is a gap in the line and not a stretch the line is drawn across. The grid is
 * used only when it is the points' own: each sits on a multiple of its step, and some two are one step apart. A
 * server that widened the bucket (an absolute window over many days, a split over many nodes) would otherwise leave
 * false gaps between its wider buckets, and a line of single points is not drawn at all. With `exact` the grid was made
 * of the step the answer names, so points far apart are gaps and nothing is guessed.
 */
export function mergeByTimestamp(
  named: Array<{ name: string; series: MetricSeries | undefined; field?: 'value' | 'peak' }>,
  { fill, exact = false }: { fill?: number[]; exact?: boolean } = {},
): Array<Record<string, number>> {
  const rows = new Map<number, Record<string, number>>();
  const step = fill && fill.length > 1 ? fill[1] - fill[0] : 0;
  const at = new Set(
    named
      .flatMap(({ series }) => (series?.points ?? []).map((point) => Date.parse(point.ts)))
      .filter((ts) => !Number.isNaN(ts)),
  );
  const onGrid =
    step > 0 && [...at].every((ts) => ts % step === 0) && (exact || [...at].some((ts) => at.has(ts + step)));
  if (onGrid) for (const ts of fill!) rows.set(ts, { ts });
  for (const { name, series, field = 'value' } of named) {
    for (const point of series?.points ?? []) {
      const ts = Date.parse(point.ts);
      if (Number.isNaN(ts)) continue;
      const value = field === 'peak' ? point.peak : point.value;
      if (value === null || value === undefined) continue;
      const row = rows.get(ts) ?? { ts };
      row[name] = value;
      rows.set(ts, row);
    }
  }
  return [...rows.keys()].sort((a, b) => a - b).map((ts) => rows.get(ts)!);
}

/** The last point of a series, or `null` when there is none to state. */
export function latest(series: MetricSeries | undefined): number | null {
  const points = series?.points;
  if (!points || points.length === 0) return null;
  return points.at(-1)!.value;
}

/** The first point of a series, for stating movement across the window. */
export function earliest(series: MetricSeries | undefined): number | null {
  const points = series?.points;
  if (!points || points.length === 0) return null;
  return points[0].value;
}

/** Depth runs to millions on a real cluster; an axis tick cannot carry the digits. A thousand is k, as on the lanes. */
export function formatCount(value: number): string {
  return formatCompact(value);
}

export function formatExact(value: number): string {
  return formatNumber(Math.round(value));
}

export function formatRate(value: number): string {
  // A slow trickle is not nothing, and a quarter is not 0.3.
  if (value > 0 && value < 1) return String(Number(value.toFixed(value < 0.01 ? 3 : 2)));
  return formatTenths(value);
}
