import { useId, useMemo, useState } from 'react';
import { Button, Group, Text } from '@mantine/core';

import { EmptyState } from '../../ui/EmptyState.tsx';
import { OutcomeSummary, type OutcomeRow } from '../../ui/NodeOutcomeSummary.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { DataTable, type Column } from '../../ui/table/index.ts';
import type { SearchClusterEvent, SearchClusterRef, SearchRow, SearchTailEvent } from './api.ts';
import { stateWords } from './ClusterStrip.tsx';
import { noticeLine } from './notices.ts';
import { SYSTEM_WORD } from './scopeLabels.ts';
import { formatNumber } from '../../ui/number.ts';

interface Row {
  key: string;
  name: string;
  system: string;
  event: SearchClusterEvent | null;
  /** Only the tail's last row, which is the gap and not a cluster. */
  gap: string | null;
}

/** The state's words as the State column shows them, so the column is measured at the width it will draw. */
function stateLabel(c: SearchClusterEvent): string {
  return c.state === 'COMPLETE' && toneOf(c) === 'warning' ? 'Window limited' : stateWords(c);
}

/** What to do about a cluster that was not searched, in words: the fix, not the cause. */
export function fixOf(c: SearchClusterEvent, name: string): string | null {
  if (c.cause?.next) return c.cause.next;
  switch (c.reason) {
    case 'PERMISSION':
      return `Ask for message:read on ${name}`;
    case 'UNREADABLE':
      return 'Use a stream, or turn on capture';
    case 'NO_COLUMN':
      return 'Drop the condition on key, partition or offset to search this cluster';
    case 'UNMATCHED':
      return 'Check the name in FROM; each system reads wildcards its own way (see Examples)';
    case 'BUDGET':
      return 'Narrow the time window';
    case 'BUSY':
      return 'Run it again when your running searches finish';
    case 'REVOKED':
      return `Your access to ${name} was withdrawn; ask for message:read again`;
    default:
      return null;
  }
}

function toneOf(c: SearchClusterEvent): 'neutral' | 'warning' | 'danger' {
  if (c.state === 'FAILED' || c.cause?.code === 'UNREACHABLE') return 'danger';
  if (c.state === 'NOT_SEARCHED' && (c.reason === 'UNMATCHED' || c.reason === 'NO_COLUMN')) return 'neutral';
  if (c.state === 'PARTIAL' || c.state === 'NOT_SEARCHED') return 'warning';
  if (c.notices.some((n) => n.code === 'BROWSE_WINDOW')) return 'warning';
  return 'neutral';
}

const SOURCE_WORD = { BROKER: 'Live', INDEX: 'Index', MIXED: 'Mixed' } as const;

function gapWords(tail: SearchTailEvent): string {
  return tail.gap.messages === null
    ? `Unobserved: estimate unavailable${tail.gap.unavailableReason ? `: ${tail.gap.unavailableReason}` : ''}`
    : `Unobserved: about ${formatNumber(tail.gap.messages)} messages`;
}

/**
 * A cluster's nodes as far as the search can tell: the ones that delivered rows, each with how many. A node that
 * answered with nothing matching is not listed, and the summary says so rather than implying every node answered.
 */
export function nodesOf(rows: readonly SearchRow[], clusterId: string): OutcomeRow[] {
  const counts = new Map<string, { name: string; count: number }>();
  for (const r of rows) {
    if (r.clusterId !== clusterId) continue;
    const seen = counts.get(r.nodeId) ?? { name: r.nodeName, count: 0 };
    seen.count += 1;
    counts.set(r.nodeId, seen);
  }
  return [...counts.entries()].map(([key, n]) => ({
    key,
    name: n.name,
    count: formatNumber(n.count),
    status: n.count === 1 ? '1 row read' : `${formatNumber(n.count)} rows read`,
  }));
}

/**
 * One row per cluster: what it was, how it ended and why, in words (design 2.5). A failed row carries Retry; a cluster
 * that was not searched says its fix. A tail ends with an "Unobserved" row that states the gap the sample could not see.
 */
export function OutcomeTab({
  clusters,
  refs,
  rows: found,
  tail,
  tailing,
  onRetry,
}: Readonly<{
  clusters: readonly SearchClusterEvent[];
  /** The rows read so far: the only record of which nodes of a cluster answered. */
  rows: readonly SearchRow[];
  refs: ReadonlyMap<string, SearchClusterRef>;
  tail: SearchTailEvent | null;
  tailing: boolean;
  onRetry: (clusterId: string) => void;
}>) {
  const [openId, setOpenId] = useState<string | null>(null);
  const panelId = useId();
  const rows = useMemo<Row[]>(() => {
    const base = clusters.map<Row>((event) => {
      const ref = refs.get(event.clusterId);
      return {
        key: event.clusterId,
        name: ref?.name ?? event.clusterId,
        system: ref ? SYSTEM_WORD[ref.system] : '',
        event,
        gap: null,
      };
    });
    return tailing && tail
      ? [...base, { key: '~gap', name: 'Unobserved', system: '', event: null, gap: gapWords(tail) }]
      : base;
  }, [clusters, refs, tail, tailing]);

  const columns = useMemo<Column<Row>[]>(
    () => [
      { id: 'cluster', header: 'Cluster', accessor: (r) => r.name, kind: 'identifier', priority: 'essential' },
      { id: 'system', header: 'System', accessor: (r) => r.system, kind: 'text', priority: 'low', min: 8, max: 14 },
      {
        id: 'state',
        header: 'State',
        accessor: (r) => (r.event ? stateLabel(r.event) : ''),
        cell: (r) => (r.event ? <StatusBadge tone={toneOf(r.event)}>{stateLabel(r.event)}</StatusBadge> : null),
        kind: 'status',
        badge: true,
        priority: 'essential',
      },
      {
        id: 'source',
        header: 'Source',
        accessor: (r) => (r.event ? (r.event.source ? SOURCE_WORD[r.event.source] : '') : ''),
        kind: 'text',
        priority: 'low',
        min: 6,
        max: 10,
      },
      {
        id: 'examined',
        header: 'Examined',
        accessor: (r) => r.event?.examined ?? '',
        kind: 'number',
        priority: 'high',
      },
      { id: 'matched', header: 'Matched', accessor: (r) => r.event?.matched ?? '', kind: 'number', priority: 'high' },
      {
        id: 'cause',
        header: 'Cause',
        accessor: (r) => r.gap ?? r.event?.cause?.message ?? r.event?.notices.map(noticeLine).join(' ') ?? '',
        kind: 'text',
        priority: 'high',
        wrap: true,
      },
      {
        id: 'nodes',
        header: 'Nodes',
        accessor: (r) => (r.event ? nodesOf(found, r.key).length : ''),
        cell: (r) => {
          if (!r.event) return null;
          const open = openId === r.key;
          return (
            <Button
              size="compact-xs"
              variant={open ? 'light' : 'default'}
              aria-expanded={open}
              aria-controls={panelId}
              aria-label={`Nodes of ${r.name}`}
              onClick={() => setOpenId(open ? null : r.key)}
            >
              {open ? 'Hide nodes' : 'Nodes'}
            </Button>
          );
        },
        kind: 'text',
        priority: 'high',
      },
      {
        id: 'next',
        header: 'Next',
        accessor: (r) => (r.event ? (fixOf(r.event, r.name) ?? '') : ''),
        cell: (r) => {
          if (!r.event) return null;
          const fix = fixOf(r.event, r.name);
          if (r.event.state !== 'FAILED' || !r.event.retryable) return fix;
          return (
            <Group gap="xs" wrap="wrap">
              {fix ? <span>{fix}</span> : null}
              <Button size="compact-xs" variant="default" onClick={() => onRetry(r.key)} aria-label={`Retry ${r.name}`}>
                Retry
              </Button>
            </Group>
          );
        },
        kind: 'text',
        priority: 'essential',
        wrap: true,
      },
    ],
    [onRetry, found, openId, panelId],
  );

  const open = rows.find((r) => r.key === openId && r.event) ?? null;
  const nodes = open ? nodesOf(found, open.key) : [];
  return (
    <>
      <DataTable
        variant="static"
        // As tall as its rows, so the nodes of an opened cluster sit right under the table.
        height={{ maxRows: 50 }}
        label="Outcome per cluster"
        storageKey="sql.outcome"
        columns={columns}
        data={rows}
        rowKey={(r) => r.key}
        empty={
          <EmptyState
            kind="empty"
            title="No cluster answered yet"
            description="Each cluster appears here once it starts."
          />
        }
      />
      <div id={panelId}>
        {open?.event ? (
          <div>
            <Text size="xs" fw="strong" mb="xs">{`Nodes of ${open.name}`}</Text>
            {nodes.length > 0 ? (
              <OutcomeSummary
                verdict={`${nodes.length} ${nodes.length === 1 ? 'node' : 'nodes'} delivered rows`}
                rows={nodes}
              />
            ) : (
              <Text size="sm" c="dimmed">
                No node of this cluster has delivered a row. A node that answered with nothing matching is not listed.
              </Text>
            )}
            {open.event.notices.length > 0 ? (
              <ul>
                {open.event.notices.map((n) => (
                  <li key={n.code}>
                    <Text size="xs">{noticeLine(n)}</Text>
                  </li>
                ))}
              </ul>
            ) : null}
          </div>
        ) : null}
      </div>
    </>
  );
}
