import { formatExact } from '../../kernel/metrics/axis.ts';
import type { MetricSeries } from './api.ts';
import { MetricPlot, type PlotTime } from './MetricPlot.tsx';

/** How many consumers were connected: a drop to none beside a climbing depth is the usual incident. */
export function ConsumersChart({ series, ...time }: PlotTime & Readonly<{ series: MetricSeries | undefined }>) {
  return (
    <MetricPlot
      label="Connected consumers"
      time={time}
      format={formatExact}
      integral
      lines={[{ key: 'consumers', label: '', series, weight: 'strong' }]}
    />
  );
}
