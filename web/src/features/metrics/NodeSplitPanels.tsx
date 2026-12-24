import { NotRefreshed } from '../../kernel/api/NotRefreshed.tsx';
import { unreadable } from '../../kernel/api/unreadable.ts';
import type { ResourceRef } from '../../kernel/api/resourceId.ts';
import { useMemo, useState } from 'react';
import { Stack, Text } from '@mantine/core';

import { useServerNow } from '../../kernel/time/time.ts';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { rangeSpec, type MetricRange } from '../../kernel/time/ranges.ts';
import { useMetrics, type MetricNodeSeries, type MetricSeriesResponse } from './api.ts';
import { formatCount, formatRate, latest } from '../../kernel/metrics/axis.ts';
import { ChartCursorContext, chartCursor } from '../../kernel/metrics/chartCursor.ts';
import { MetricPlot, type PlotTime } from './MetricPlot.tsx';
import classes from './NodeSplit.module.css';

const METRICS = ['openbroker.backlog', 'openbroker.enqueued', 'openbroker.acknowledged'];
const SMALL = 120;

const series = (node: MetricNodeSeries, metric: string) => node.series.find((s) => s.metric === metric);
/** The shared scale's top: the largest value across every node, rounded up to a readable figure. */
const peak = (nodes: MetricNodeSeries[], metrics: string[]) => {
  const max = Math.max(
    1,
    ...nodes.flatMap((n) => metrics.flatMap((m) => (series(n, m)?.points ?? []).map((p) => p.value ?? 0))),
  );
  const unit = 10 ** Math.floor(Math.log10(max));
  return Math.ceil(max / unit) * unit;
};

/**
 * A subscription's history as small multiples, one per broker node, on one shared scale (ADR-0110): a
 * node's chart is comparable with its neighbour's at a glance, and no node is told apart by colour.
 * Each node leads with its latest figures in words, so the charts are never the only carrier.
 */
export function NodeSplitCharts({ response, ...time }: PlotTime & Readonly<{ response: MetricSeriesResponse }>) {
  const nodes = response.byNode ?? [];
  const depthMax = peak(nodes, ['openbroker.backlog']);
  const rateMax = peak(nodes, ['openbroker.enqueued', 'openbroker.acknowledged']);

  if (nodes.length === 0) {
    return (
      <Text size="sm" c="dimmed">
        No node has served this subscription in this window.
      </Text>
    );
  }

  return (
    <Stack gap="xs">
      {response.truncated ? (
        <Text size="xs" c="dimmed">
          Adjusted to keep the split bounded: each bucket is {response.step}, and at most 16 nodes are shown.
        </Text>
      ) : null}
      <div className={classes.grid}>
        {nodes.map((node) => {
          const depth = latest(series(node, 'openbroker.backlog'));
          const added = latest(series(node, 'openbroker.enqueued'));
          const acked = latest(series(node, 'openbroker.acknowledged'));
          return (
            <section key={node.nodeId} className={classes.node} aria-label={`History on ${node.nodeName}`}>
              <Text size="sm" fw="strong">
                {node.nodeName}
              </Text>
              {!node.sampled ? (
                <Text size="sm" c="dimmed">
                  Not sampled in this window, which is not the same as empty.
                </Text>
              ) : (
                <>
                  <Text size="xs" c="dimmed" className={classes.figures}>
                    Latest: {depth === null ? 'no depth' : `${formatCount(depth)} waiting`} · in{' '}
                    {added === null ? 'unknown' : `${formatRate(added)} msg/s`} · out{' '}
                    {acked === null ? 'unknown' : `${formatRate(acked)} msg/s`}
                  </Text>
                  <Text size="xs" fw="strong" c="dimmed">
                    Depth, messages
                  </Text>
                  <MetricPlot
                    label={`Depth on ${node.nodeName}`}
                    time={time}
                    height={SMALL}
                    most={depthMax}
                    format={formatCount}
                    lines={[{ key: 'depth', label: '', series: series(node, 'openbroker.backlog'), weight: 'strong' }]}
                  />
                  <Text size="xs" fw="strong" c="dimmed">
                    Added and acked, msg/s
                  </Text>
                  <MetricPlot
                    label={`Added and acknowledged a second on ${node.nodeName}`}
                    time={time}
                    height={SMALL}
                    most={rateMax}
                    format={formatRate}
                    lines={[
                      { key: 'added', label: 'Added', series: series(node, 'openbroker.enqueued'), weight: 'quiet' },
                      {
                        key: 'acked',
                        label: 'Acked',
                        series: series(node, 'openbroker.acknowledged'),
                        weight: 'strong',
                      },
                    ]}
                  />
                </>
              )}
            </section>
          );
        })}
      </div>
    </Stack>
  );
}

/** A subscription's per-node history in the flow view's pane (`flow.selection.panels`). */
export function NodeSplitPanels({
  clusterId,
  subscription,
  range,
}: Readonly<{
  clusterId: string;
  subscription: ResourceRef;
  range: MetricRange;
}>) {
  const [cursor] = useState(chartCursor);
  const spec = rangeSpec(range);
  const tick = useServerNow(spec.stepMs);
  const { from, to } = useMemo(() => {
    const end = Math.floor(tick / spec.stepMs) * spec.stepMs;
    return { from: end - spec.windowMs, to: end };
  }, [tick, spec.stepMs, spec.windowMs]);
  const metrics = useMetrics(
    clusterId,
    {
      metrics: METRICS,
      resource: subscription.id,
      from: new Date(from).toISOString(),
      to: new Date(to).toISOString(),
      step: spec.step,
      splitBy: 'NODE',
    },
    Math.max(15_000, spec.stepMs),
  );

  if (unreadable(metrics)) {
    return <ErrorState error={metrics.error} variant="inline" onRetry={() => void metrics.refetch()} />;
  }
  if (!metrics.data) return <LoadingState label="Loading history per node" blockSize="17rem" />;
  return (
    <ChartCursorContext value={cursor}>
      <NotRefreshed query={metrics} />
      <NodeSplitCharts response={metrics.data} step={metrics.data.step} range={range} from={from} to={to} />
    </ChartCursorContext>
  );
}
