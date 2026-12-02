import { Link } from '@tanstack/react-router';
import { Popover, Text, VisuallyHidden } from '@mantine/core';

import { elapsedLabel } from '../../kernel/time/time.ts';
import { BacklogCell } from '../../ui/BacklogCell.tsx';
import { backlogWords } from '../../ui/backlog.ts';
import linkClasses from '../../ui/InlineLink.module.css';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import type { Column } from '../../ui/table/index.ts';
import type { EstateClusterRow } from './api.ts';
import classes from './Overview.module.css';
import { RateSparkline } from './RateSparkline.tsx';

/** A cluster's row with the name of its system, so one table holds every system. */
export type ClusterTableRow = EstateClusterRow & { systemName: string };

type Tone = 'neutral' | 'warning' | 'danger';

const HEALTH_WORD: Record<EstateClusterRow['health'], string> = {
  OK: 'Healthy',
  DEGRADED: 'Degraded',
  CRITICAL: 'Critical',
  UNKNOWN: 'Unknown',
};

/**
 * A cluster's state in one word. A cluster whose brokers do not answer is unreachable, which is a different fact
 * from a degraded one, so it is never called by its last health.
 */
function stateOf(c: EstateClusterRow): { word: string; tone: Tone } {
  if (c.reachability === 'NEVER_CONTACTED') return { word: 'Never contacted', tone: 'warning' };
  if (c.reachability === 'UNREACHABLE') return { word: 'Unreachable', tone: 'danger' };
  if (c.health === 'CRITICAL') return { word: HEALTH_WORD.CRITICAL, tone: 'danger' };
  if (c.health === 'DEGRADED') return { word: HEALTH_WORD.DEGRADED, tone: 'warning' };
  return { word: c.reachability === 'PARTIAL' ? 'Partly reachable' : HEALTH_WORD[c.health], tone: 'neutral' };
}

/** A figure that may be unknown: unknown reads "Unavailable", never 0. */
const figure = (value: number | null | undefined) => (value == null ? 'Unavailable' : value.toLocaleString());

/**
 * Words with their reason. The words are the control that explains them, as the backlog cell's figure is: a keyboard
 * reaches it, a pointer clicks it, and a screen reader hears the reason with the words.
 */
function Reasoned({ words, reason }: Readonly<{ words: string; reason?: string | null }>) {
  if (!reason) return <span>{words}</span>;
  return (
    <Popover width="18rem" position="bottom" withArrow shadow="md">
      <Popover.Target>
        <button type="button" className={classes.explain}>
          {words}
          <VisuallyHidden component="span">: {reason}</VisuallyHidden>
        </button>
      </Popover.Target>
      <Popover.Dropdown>
        <Text size="xs">{reason}</Text>
      </Popover.Dropdown>
    </Popover>
  );
}

/** The clusters of one system side by side, every figure either read or said to be unavailable. */
export function estateClusterColumns(now: number, alertingEnabled = true): Column<ClusterTableRow>[] {
  return [
    {
      id: 'name',
      header: 'Name',
      accessor: (c) => c.name,
      cell: (c) => (
        <Link to={`/clusters/${c.id}`} className={linkClasses.link}>
          {c.name}
        </Link>
      ),
      kind: 'identifier',
      priority: 'essential',
    },
    { id: 'system', header: 'System', accessor: (c) => c.systemName, kind: 'text', priority: 'high', max: 28 },
    {
      id: 'health',
      header: 'Health',
      description: 'Unreachable means no broker answers; it is not the same as degraded',
      accessor: (c) => stateOf(c).word,
      cell: (c) => <StatusBadge tone={stateOf(c).tone}>{stateOf(c).word}</StatusBadge>,
      kind: 'status',
      badge: true,
      priority: 'essential',
    },
    {
      id: 'cause',
      header: 'Cause',
      accessor: (c) => c.healthCause ?? '',
      kind: 'text',
      priority: 'high',
    },
    {
      id: 'nodes',
      header: 'Nodes',
      accessor: (c) => `${c.nodes.reachable} of ${c.nodes.total} reachable`,
      kind: 'status',
      priority: 'high',
    },
    {
      id: 'backlog',
      header: 'Backlog',
      description: 'Messages waiting. ≈ marks an estimate, and Unavailable says why the figure could not be read',
      accessor: (c) => backlogWords({ ...c.backlog, breakdown: false }),
      cell: (c) => <BacklogCell backlog={{ ...c.backlog, breakdown: false }} subject={c.name} />,
      kind: 'number',
      priority: 'essential',
    },
    {
      id: 'inFlight',
      header: 'In flight',
      description: 'Messages delivered to a consumer and not yet acknowledged',
      accessor: (c) => figure(c.inFlight),
      kind: 'number',
      priority: 'high',
    },
    {
      id: 'consumers',
      header: 'Consumers',
      short: 'Cons.',
      accessor: (c) => figure(c.consumers),
      kind: 'number',
      priority: 'high',
    },
    {
      id: 'deadLetters',
      header: 'Dead letters',
      description: 'Messages in dead-letter destinations. Not applicable on a system that has none',
      accessor: (c) => {
        if (c.deadLetters.state === 'NOT_APPLICABLE') return 'Not applicable';
        return c.deadLetters.state === 'OK' ? figure(c.deadLetters.count) : 'Unavailable';
      },
      cell: (c) => {
        const { state, count, reason } = c.deadLetters;
        if (state === 'NOT_APPLICABLE') return <Reasoned words="Not applicable" reason={reason} />;
        if (state === 'UNAVAILABLE') return <Reasoned words="Unavailable" reason={reason} />;
        // A count over only the destinations the caller may read says so.
        return reason ? <Reasoned words={figure(count)} reason={reason} /> : figure(count);
      },
      kind: 'number',
      priority: 'high',
    },
    {
      id: 'alerts',
      header: 'Alerts',
      description: 'Alerts firing now. Withheld without the alert:read permission on the cluster',
      accessor: (c) =>
        !alertingEnabled ? 'Off' : c.firingAlerts == null ? 'Withheld' : c.firingAlerts.toLocaleString(),
      cell: (c) =>
        !alertingEnabled ? (
          <Reasoned words="Off" reason="Alerting is turned off in this installation." />
        ) : c.firingAlerts == null ? (
          <Reasoned words="Withheld" reason="Reading a cluster’s alerts needs the alert:read permission on it." />
        ) : (
          c.firingAlerts.toLocaleString()
        ),
      kind: 'number',
      priority: 'high',
    },
    {
      id: 'rate',
      header: 'Messages added',
      description: 'Messages added over the last hour; a gap is a period nobody sampled',
      accessor: (c) => c.rate.state,
      cell: (c) => <RateSparkline rate={c.rate} />,
      kind: 'status',
      // Wide enough for the sparkline (96px), whatever the words in the cell measure.
      min: 13,
      max: 13,
      priority: 'low',
    },
    {
      id: 'figures',
      header: 'Figures',
      description: 'Whether the figures are current. A stale cluster keeps its last figures, with their age',
      accessor: (c) => c.freshness.state,
      cell: (c) => {
        const { state, asOf, reason } = c.freshness;
        if (state === 'LIVE') return 'Current';
        if (state === 'UNAVAILABLE') return <Reasoned words="Unavailable" reason={reason} />;
        const age = asOf ? `, ${elapsedLabel(now - Date.parse(asOf))} old` : '';
        return <StatusBadge tone="warning">{`Stale${age}`}</StatusBadge>;
      },
      kind: 'status',
      badge: true,
      priority: 'high',
    },
  ];
}
