import type { ResourceRef } from '../../kernel/api/resourceId.ts';
import { Button, Group, SimpleGrid, Stack, Text } from '@mantine/core';
import { useNavigate } from '@tanstack/react-router';

import { useState } from 'react';

import { unreadable } from '../../kernel/api/unreadable.ts';
import { CHART_HEIGHT } from '../../kernel/metrics/ChartPanel.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { ChartCursorContext, chartCursor } from '../../kernel/metrics/chartCursor.ts';
import { useChartMoments } from '../../kernel/metrics/useChartMoments.ts';
import { useMetrics } from './api.ts';
import { useServerNow } from '../../kernel/time/time.ts';
import { rangeOfWidth, type TimeWindow } from '../../kernel/time/window.ts';
import { DepthChart } from './DepthChart.tsx';
import { rangeSpec } from './ranges.ts';
import { ThroughputChart } from './ThroughputChart.tsx';

const HOUR_MS = 3_600_000;
/** What followed the end of an alert: enough to see the subscription recover. */
const AFTER_MS = HOUR_MS / 4;

/**
 * The window the charts cover, in whole buckets as on the metrics page, so the two agree about where a bucket starts
 * (ADR-0055): the last hour, or an alert from an hour before it started until a while after it ended.
 */
function chartWindow(now: number, during: { from: string; to?: string } | undefined) {
  const start = during ? Date.parse(during.from) - HOUR_MS : now - HOUR_MS;
  const end = during?.to ? Math.min(now, Date.parse(during.to) + AFTER_MS) : now;
  const range = rangeOfWidth(end - start);
  const { step, stepMs } = rangeSpec(range);
  return { range, step, fromMs: Math.floor(start / stepMs) * stepMs, toMs: Math.ceil(end / stepMs) * stepMs };
}

/**
 * A subscription's depth and throughput: the last hour in its detail drawer (`subscription.detail.panels`), and the time of
 * the alert on an alert's page (`alert.subject.panels`), where a line marks its start.
 */
export function SubscriptionHistoryPanels({
  clusterId,
  subscription,
  onClose,
  during,
}: Readonly<{
  clusterId: string;
  subscription: ResourceRef;
  onClose: () => void;
  during?: { from: string; to?: string };
}>) {
  const subscriptionName = subscription.name;
  const navigate = useNavigate();
  const now = useServerNow(60_000);
  const { range, step, fromMs, toMs } = chartWindow(now, during);
  const from = new Date(fromMs).toISOString();
  const to = new Date(toMs).toISOString();
  const metrics = useMetrics(
    clusterId,
    {
      metrics: ['openbroker.backlog', 'openbroker.enqueued', 'openbroker.acknowledged'],
      resource: subscription.id,
      from,
      to,
      step,
    },
    false,
  );
  const byName = (name: string) => metrics.data?.series.find((s) => s.metric === name);
  const [cursor] = useState(chartCursor);
  const moments = useChartMoments({ clusters: [clusterId], subscription: subscriptionName, from, to });

  const words = during ? 'around the alert' : 'last hour';
  const mark = during && { at: Date.parse(during.from), label: 'Alert' };
  // An alert can outlive the samples of its time. Once it has ended there is then nothing to draw, and nothing to wait for.
  if (during?.to && !metrics.data?.series.some((s) => s.points.length > 0)) return null;

  // The line across the chart is this alert's own.
  const time = {
    range,
    step: metrics.data?.step,
    from: fromMs,
    to: toMs,
    mark,
    moments: moments.filter((m) => m.at !== mark?.at),
  };

  // What is not read yet, or could not be, is not "no samples". It keeps the chart's height.
  const instead = unreadable(metrics) ? (
    <ErrorState error={metrics.error} variant="inline" onRetry={() => void metrics.refetch()} />
  ) : metrics.data ? null : (
    <LoadingState label="Loading history" blockSize={CHART_HEIGHT} />
  );

  return (
    <ChartCursorContext value={cursor}>
      <Stack gap="xs">
        <Group justify="flex-end">
          {/* Navigated rather than linked: the untyped router cannot type a search
            reducer on `Link`, and the whole point here is to carry `?subject=` across. */}
          <Button
            size="xs"
            variant="subtle"
            onClick={() => {
              onClose();
              void navigate({
                to: `/clusters/${clusterId}/metrics`,
                search: { subject: subscriptionName, ...(during && ({ from, to } satisfies TimeWindow)) } as never,
              });
            }}
          >
            History
          </Button>
        </Group>
        <SimpleGrid type="container" cols={during ? { base: 1, '40rem': 2 } : 1} spacing="var(--as-space-group)">
          <Stack gap="xs">
            <Text size="xs" fw="strong" c="dimmed">
              Depth · {words}
            </Text>
            {instead ?? <DepthChart series={byName('openbroker.backlog')} {...time} />}
          </Stack>
          <Stack gap="xs">
            <Text size="xs" fw="strong" c="dimmed">
              Throughput · {words}
            </Text>
            {instead ?? (
              <ThroughputChart
                added={byName('openbroker.enqueued')}
                acked={byName('openbroker.acknowledged')}
                {...time}
              />
            )}
          </Stack>
        </SimpleGrid>
      </Stack>
    </ChartCursorContext>
  );
}
