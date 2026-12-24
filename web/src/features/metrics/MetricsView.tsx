import { useId, useMemo, useState, type ReactNode } from 'react';
import { Button, Switch, Text } from '@mantine/core';
import { useNavigate, useParams, useSearch } from '@tanstack/react-router';

import { useMetrics, type MetricSeries } from './api.ts';
import dayjs from 'dayjs';
import duration from 'dayjs/plugin/duration';

import { useRoleIds } from '../clusters/index.ts';
import { elapsedLabel } from '../../kernel/time/time.ts';
import { rangeSpec } from './ranges.ts';
import { TimeControl } from '../../kernel/time/TimeControl.tsx';
import { useTimeWindow } from '../../kernel/time/useTimeWindow.ts';
import { rangeOfWidth } from '../../kernel/time/window.ts';
import { ChartActions } from '../../kernel/metrics/ChartActions.tsx';
import { ChartCursorContext, chartCursor } from '../../kernel/metrics/chartCursor.ts';
import { useChartMoments } from '../../kernel/metrics/useChartMoments.ts';
import { ChartPanel } from '../../kernel/metrics/ChartPanel.tsx';
import { DepthChart } from './DepthChart.tsx';
import { ThroughputChart } from './ThroughputChart.tsx';
import { ConsumersChart } from './ConsumersChart.tsx';
import { MetricsTable, type WindowMetric } from './MetricsTable.tsx';
import { NodeSplitCharts } from './NodeSplitPanels.tsx';
import { currentFigures, type CurrentValue } from './currentValues.tsx';
import { earliest, formatCount, formatExact, formatRate, labelFormatter, latest } from '../../kernel/metrics/axis.ts';
import { useClusterSlot } from '../../kernel/shell/useClusterSlot.ts';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { FigureBand } from '../../ui/overview/FigureBand.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Section } from '../../ui/Section.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { Toolbar } from '../../ui/Toolbar.tsx';

const METRICS = ['openbroker.backlog', 'openbroker.consumer.count', 'openbroker.enqueued', 'openbroker.acknowledged'];

/** The controls for a subscription-scoped view: the way back to the cluster, and the per-node split. */
function SubscriptionScope({ split }: Readonly<{ split: boolean }>) {
  const navigate = useNavigate();
  return (
    <Toolbar
      label="Subscription scope"
      start={
        <>
          <Button
            size="xs"
            variant="default"
            onClick={() =>
              navigate({
                to: '.',
                search: (prev: Record<string, unknown>) => ({ ...prev, subject: undefined, split: undefined }),
              })
            }
          >
            Show the whole cluster
          </Button>
          <Switch
            label="Break down by broker node"
            checked={split}
            onChange={(event) => {
              const on = event.currentTarget.checked;
              void navigate({
                to: '.',
                search: (prev: Record<string, unknown>) => ({ ...prev, split: on ? 'node' : undefined }),
              });
            }}
          />
        </>
      }
    />
  );
}

/**
 * What the window is, in one line that is always present: so the line is there while the first read
 * is pending, and the charts beneath it do not move when a note arrives.
 */
dayjs.extend(duration);

/** A bucket width as the console writes durations ("5m"), from the ISO-8601 step the server sends ("PT5M"). */
/** A step in words, or null when the step is not an ISO-8601 duration the note can state. */
function bucketLabel(step: string): string | null {
  const ms = dayjs.duration(step).asMilliseconds();
  return Number.isFinite(ms) && ms > 0 ? elapsedLabel(ms) : null;
}

function windowNote(pending: boolean, data: { truncated?: boolean; step?: string } | undefined): string {
  if (pending) return 'Reading the window…';
  const bucket = data?.step ? bucketLabel(data.step) : null;
  if (data?.truncated) {
    // One line at desktop widths, so the toolbar keeps its height and the charts below do not move.
    return bucket
      ? `Window adjusted to ${bucket} buckets, the finest this cluster's retention allows.`
      : "Window adjusted to the finest buckets this cluster's retention allows.";
  }
  return bucket ? `Each point is a ${bucket} bucket.` : '';
}

/** A table cell in the unit of its column: depth as a count, consumers exactly, the rest as rates. */
function formatCell(name: string, value: number): string {
  if (name === 'depth') return formatCount(value);
  return name === 'consumers' ? formatExact(value) : formatRate(value);
}

/**
 * Cluster-wide (or subscription-scoped) historical metrics: depth, throughput and consumers,
 * sharing one crosshair, then whatever the enabled features add (`metrics.panels`),
 * such as request-reply latency.
 *
 * A relative range advances as time passes, quantized to the bucket width, so the
 * right-hand edge is still the present an hour after the page was opened — and so
 * the query key changes once per bucket rather than once per second (ADR-0055).
 * An absolute range never advances and never polls: it is a link to a moment.
 */
export function MetricsView() {
  const { clusterId } = useParams({ strict: false }) as { clusterId: string };
  const panels = useClusterSlot('metrics.panels', clusterId);
  const { subject, split: splitBy } = useSearch({ strict: false }) as { subject?: string; split?: 'node' };
  // The split is per subscription only (ADR-0110): a cluster total has no node series to add up to it.
  const split = Boolean(subject) && splitBy === 'node';

  const shown = useTimeWindow('1h');
  const { live } = shown;
  // A chart needs both ends; the page's address holds a window only when it has them.
  const from = shown.from!;
  const to = shown.to!;
  // Two instants have no range of their own: the axis is labelled like the range that is as wide.
  const range = shown.window?.range ?? rangeOfWidth(Date.parse(to) - Date.parse(from));
  const spec = rangeSpec(range);

  const ids = useRoleIds(clusterId);
  const metrics = useMetrics(
    clusterId,
    {
      metrics: METRICS,
      resource: subject && ids.loaded ? ids.subscription(subject) : undefined,
      from,
      to,
      step: live ? spec.step : undefined,
      splitBy: split ? 'NODE' : undefined,
    },
    live ? Math.max(15_000, spec.stepMs) : false,
    ids.loaded,
  );

  const byName = (name: string): MetricSeries | undefined => metrics.data?.series.find((s) => s.metric === name);
  const depth = byName('openbroker.backlog');
  const added = byName('openbroker.enqueued');
  const acked = byName('openbroker.acknowledged');
  const consumers = byName('openbroker.consumer.count');

  const [cursor] = useState(chartCursor);
  // The axis domain is the *requested* window, so a series that stops halfway
  // renders as a half-empty chart rather than one silently rescaled to fit.
  const fromMs = Date.parse(from);
  const toMs = Date.parse(to);

  // `isPending` alone is wrong here: `placeholderData` keeps the previous window's
  // data while a new one loads, and a skeleton over data an operator is reading is
  // worse than a slightly stale chart.
  const isPending = metrics.isPending && !metrics.data;
  const error = metrics.isError ? metrics.error : null;
  const empty = (s: MetricSeries | undefined) => !error && !isPending && !s?.points?.length;
  const scope = subject ? `subscription ${subject}` : 'this cluster';

  const moments = useChartMoments({ clusters: [clusterId], subscription: subject, from, to, live });
  const time = {
    range,
    step: metrics.data?.step,
    from: fromMs,
    to: toMs,
    moments,
    onWindow: (a: number, b: number) =>
      shown.choose({ from: new Date(a).toISOString(), to: new Date(b).toISOString() }),
  };
  const add = (title: string, ...ids: string[]) => (
    <ChartActions charts={ids.map((metric) => ({ metric, clusterId, subscription: subject }))} title={title} />
  );

  const figures: CurrentValue[] = [
    { label: 'Messages waiting', unit: 'messages', value: latest(depth), since: earliest(depth), format: formatCount },
    { label: 'Messages added', unit: 'msg/s', value: latest(added), since: earliest(added), format: formatRate },
    { label: 'Messages acknowledged', unit: 'msg/s', value: latest(acked), since: earliest(acked), format: formatRate },
    {
      label: 'Consumers',
      unit: 'connected',
      value: latest(consumers),
      since: earliest(consumers),
      format: formatExact,
    },
  ];

  // A long range ends with its last whole bucket, up to a day ago, and an absolute one whenever it was asked to.
  const figuresLabel = live && spec.stepMs <= 3_600_000 ? 'Current values' : `Values at ${labelFormatter('1h')(toMs)}`;

  const windowMetrics = useMemo(
    () => [
      { name: 'depth', label: 'Depth', series: depth },
      { name: 'added', label: 'Added (msg/s)', series: added },
      { name: 'acked', label: 'Acked (msg/s)', series: acked },
      { name: 'consumers', label: 'Consumers', series: consumers },
    ],
    [depth, added, acked, consumers],
  );

  return (
    <ChartCursorContext value={cursor}>
      <Page>
        <PageHeader
          title="Metrics"
          description={
            subject ? (
              <>
                These series cover <strong>{subject}</strong> only.
              </>
            ) : (
              "Depth, throughput and consumers over time, from Rahdar's own samples."
            )
          }
          meta={subject ? <StatusBadge tone="info">{subject}</StatusBadge> : undefined}
        />

        {subject ? <SubscriptionScope split={split} /> : null}

        <Toolbar
          label="Metrics window"
          start={<TimeControl shown={shown} />}
          end={
            <Text size="xs" c="dimmed" role="status">
              {windowNote(isPending, metrics.data)}
            </Text>
          }
        />

        <FigureBand label={figuresLabel} figures={currentFigures(figures)} loading={isPending} />

        <ChartPanel
          title="Depth"
          actions={add('Messages waiting', 'openbroker.backlog')}
          unit="messages"
          isPending={isPending}
          error={error}
          isEmpty={empty(depth)}
          emptyLabel={`No depth samples for ${scope} in this window. Depth is recorded on the subscription sweep, so a cluster registered within the last few minutes has none yet.`}
        >
          <DepthChart series={depth} total={!subject} {...time} />
        </ChartPanel>

        <ChartPanel
          title="Throughput"
          actions={add('Throughput', 'openbroker.enqueued', 'openbroker.acknowledged')}
          unit="messages per second"
          isPending={isPending}
          error={error}
          isEmpty={empty(added) && empty(acked)}
          emptyLabel={`No throughput samples for ${scope} in this window. A rate needs two samples in the window to exist at all, so a very narrow range on a newly registered cluster is empty rather than zero.`}
        >
          <ThroughputChart added={added} acked={acked} {...time} />
        </ChartPanel>

        <ChartPanel
          title="Consumers"
          actions={add('Consumers', 'openbroker.consumer.count')}
          unit="connected consumers"
          isPending={isPending}
          error={error}
          isEmpty={empty(consumers)}
          emptyLabel={`No consumer samples for ${scope} in this window.`}
        >
          <ConsumersChart series={consumers} {...time} />
        </ChartPanel>

        {split && metrics.data && !error ? (
          <Section
            title="Per broker node"
            description="One scale for every node. Together they add up to the totals above."
          >
            <NodeSplitCharts response={metrics.data} {...time} moments={undefined} />
          </Section>
        ) : null}

        {panels.map(({ id, Component }) => (
          <Component key={id} clusterId={clusterId} />
        ))}

        <WindowTable pending={isPending} failed={error !== null} metrics={windowMetrics} />
      </Page>
    </ChartCursorContext>
  );
}

/**
 * The window as a table, behind a disclosure: the plots are the way in, and the table is for the
 * operator who needs an exact value or cannot read a plot. Its section is always there, so opening
 * it never moves what is below.
 */
function WindowTable({
  pending,
  failed,
  metrics,
}: Readonly<{ pending: boolean; failed: boolean; metrics: WindowMetric[] }>) {
  const [shown, setShown] = useState(false);
  const bodyId = useId();
  let body: ReactNode = null;
  if (shown) {
    if (pending) body = <LoadingState label="Loading the window" blockSize="12rem" />;
    else if (failed) body = <Text size="sm">The window could not be read, so there are no buckets to list.</Text>;
    else body = <MetricsTable metrics={metrics} format={formatCell} />;
  }
  return (
    <Section
      title="This window as a table"
      actions={
        <Button
          size="xs"
          variant="default"
          aria-expanded={shown}
          aria-controls={bodyId}
          onClick={() => setShown((on) => !on)}
        >
          {shown ? 'Hide the table' : 'Show this window as a table'}
        </Button>
      }
    >
      <div id={bodyId}>{body}</div>
    </Section>
  );
}
