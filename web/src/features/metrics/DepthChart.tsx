import { formatCount } from '../../kernel/metrics/axis.ts';
import type { MetricSeries } from './api.ts';
import { MetricPlot, type PlotTime } from './MetricPlot.tsx';

/**
 * How deep it was: each bucket's average with its peak above it, or, with `total`, the cluster's depth at each bucket's
 * end, the sum of every subscription's latest sample, which has no peak (ADR-0127).
 */
export function DepthChart({
  series,
  total = false,
  ...time
}: PlotTime & Readonly<{ series: MetricSeries | undefined; total?: boolean }>) {
  return (
    <MetricPlot
      label={total ? 'Messages waiting' : 'Messages waiting, mean and peak'}
      time={time}
      format={formatCount}
      lines={[
        { key: 'depth', label: total ? '' : 'Mean', series, weight: 'strong' },
        ...(total ? [] : [{ key: 'peak', label: 'Peak', series, field: 'peak' as const, weight: 'before' as const }]),
      ]}
    />
  );
}
