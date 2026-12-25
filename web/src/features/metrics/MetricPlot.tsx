import { CHART_HEIGHT_PX } from '../../kernel/metrics/ChartPanel.tsx';
import { bucketGrid, mergeByTimestamp, secondsOf } from '../../kernel/metrics/axis.ts';
import { TimeChart, type ChartMoment, type TimeSeries } from '../../kernel/metrics/TimeChart.tsx';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import type { MetricSeries } from './api.ts';
import { rangeSpec, type MetricRange } from './ranges.ts';

export interface PlotLine extends Pick<TimeSeries, 'key' | 'label' | 'weight'> {
  series: MetricSeries | undefined;
  /** The highest sample of each bucket in place of their mean. */
  field?: 'peak';
}

/** What every chart of this feature is given: its time, and what happened in it. */
export interface PlotTime {
  range: MetricRange;
  /** How wide the answer's buckets are, as the server writes it. */
  step?: string;
  from: number;
  to: number;
  moments?: readonly ChartMoment[];
  mark?: { at: number; label?: string };
  onWindow?: (from: number, to: number) => void;
}

/** Series of one unit over the window that was asked for, so one that stops halfway leaves its half empty. */
export function MetricPlot({
  label,
  lines,
  format,
  time: { range, step, from, to, moments, mark, onWindow },
  height = CHART_HEIGHT_PX,
  most,
  integral,
}: Readonly<{
  label: string;
  lines: readonly PlotLine[];
  format: (value: number) => string;
  time: PlotTime;
  height?: number;
  most?: number;
  integral?: boolean;
}>) {
  useDisplayZone();
  // The server may have widened the buckets that were asked for.
  const seconds = (step && secondsOf(step)) || rangeSpec(range).stepMs / 1_000;
  const rows = mergeByTimestamp(
    lines.map(({ key, series, field }) => ({ name: key, series, field })),
    { fill: bucketGrid(from, to, seconds), exact: true },
  );
  return (
    <TimeChart
      label={label}
      // A sample is known when its bucket closes.
      times={rows.map((row) => Math.min(row.ts + seconds * 1_000, to))}
      window={[from, to]}
      series={lines.map(({ key, label: name, weight }) => ({
        key,
        label: name,
        weight,
        values: rows.map((row) => row[key] ?? null),
      }))}
      format={format}
      height={height}
      fromZero
      most={most}
      integral={integral}
      moments={moments}
      mark={mark}
      onWindow={onWindow}
    />
  );
}
