import { rangeSpec, type MetricRange } from '../time/ranges.ts';
import { useDisplayZone } from '../time/timezone.ts';
import { CHART_HEIGHT_PX, ChartPanel } from './ChartPanel.tsx';
import { formatCount, formatRate, mergeByTimestamp, rangeGrid, secondsOf } from './axis.ts';
import { usePluginSeries } from './pluginSeries.ts';
import { TimeChart } from './TimeChart.tsx';
import { formatPercent } from '../../ui/number.ts';

const UNITS: Record<string, { label: string; format: (v: number) => string }> = {
  count: { label: 'count', format: formatCount },
  per_second: { label: 'per second', format: formatRate },
  ms: { label: 'ms', format: formatRate },
  ratio: { label: 'share', format: (v) => formatPercent(v) },
};

/**
 * Rahdar's time-proportional chart of one plugin metric for one subject (ADR-0055, ADR-0113):
 * a titled panel that tells loading, failure and an empty window apart, over a live range.
 */
export function MetricChart({
  clusterId,
  metric,
  subject,
  title,
  range = '1h',
  emptyLabel = 'No samples yet. Metrics are sampled on every subscription scrape, about every 15 seconds.',
}: Readonly<{
  clusterId: string;
  metric: string;
  subject: string;
  title: string;
  range?: MetricRange;
  emptyLabel?: string;
}>) {
  useDisplayZone();
  const result = usePluginSeries(clusterId, metric, subject, range);
  const series = result.data?.series[0];
  const unit = UNITS[series?.unit ?? 'count'] ?? UNITS.count;
  const fromMs = Date.parse(result.window.from);
  const toMs = Date.parse(result.window.to);
  const stepMs = (result.data && secondsOf(result.data.step) * 1_000) || rangeSpec(range).stepMs;
  const data = mergeByTimestamp([{ name: 'value', series }], { fill: rangeGrid(range, fromMs, toMs) });
  const error = result.isError ? result.error : null;
  const isPending = result.isPending && !result.data;

  return (
    <ChartPanel
      title={title}
      unit={unit.label}
      isPending={isPending}
      error={error}
      isEmpty={!error && !isPending && (series?.points ?? []).length === 0}
      emptyLabel={emptyLabel}
    >
      <TimeChart
        label={`${title}, ${unit.label}`}
        // A sample is known when its bucket closes.
        times={data.map((row) => Math.min(row.ts + stepMs, toMs))}
        window={[fromMs, toMs]}
        series={[{ key: 'value', label: '', values: data.map((row) => row.value ?? null), weight: 'strong' }]}
        format={unit.format}
        height={CHART_HEIGHT_PX}
        fromZero
      />
    </ChartPanel>
  );
}
