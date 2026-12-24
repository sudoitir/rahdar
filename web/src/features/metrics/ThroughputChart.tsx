import { formatRate } from '../../kernel/metrics/axis.ts';
import type { MetricSeries } from './api.ts';
import { MetricPlot, type PlotTime } from './MetricPlot.tsx';

/** What was added against what was acknowledged, on one axis: the space between them is the backlog that grows. */
export function ThroughputChart({
  added,
  acked,
  ...time
}: PlotTime & Readonly<{ added: MetricSeries | undefined; acked: MetricSeries | undefined }>) {
  return (
    <MetricPlot
      label="Messages added and acknowledged a second"
      time={time}
      format={formatRate}
      lines={[
        { key: 'added', label: 'Added', series: added, weight: 'quiet' },
        { key: 'acked', label: 'Acked', series: acked, weight: 'strong' },
      ]}
    />
  );
}
