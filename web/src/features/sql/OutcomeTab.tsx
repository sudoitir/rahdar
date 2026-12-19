import { useMemo } from 'react';
import { Button, Group } from '@mantine/core';

import { EmptyState } from '../../ui/EmptyState.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { DataTable, type Column } from '../../ui/table/index.ts';
import type { SearchClusterEvent, SearchClusterRef, SearchTailEvent } from './api.ts';
import { stateWords } from './ClusterStrip.tsx';
import { noticeLine } from './notices.ts';
import { SYSTEM_WORD } from './scopeLabels.ts';

const number = new Intl.NumberFormat('en-US');

interface Row {
  key: string;
  name: string;
  system: string;
  event: SearchClusterEvent | null;
  /** Only the tail's last row, which is the gap and not a cluster. */
  gap: string | null;
}

/** What to do about a cluster that was not searched, in words: the fix, not the cause. */
export function fixOf(c: SearchClusterEvent, name: string): string | null {
  if (c.cause?.next) return c.cause.next;
  switch (c.reason) {
    case 'PERMISSION':
      return `Ask for message:read on ${name}`;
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
  if (c.state === 'FAILED') return 'danger';
  if (c.state === 'PARTIAL' || c.state === 'NOT_SEARCHED') return 'warning';
  return 'neutral';
}

const SOURCE_WORD = { BROKER: 'Live', INDEX: 'Index', MIXED: 'Mixed' } as const;

function gapWords(tail: SearchTailEvent): string {
  return tail.gap.messages === null
    ? `Unobserved: estimate unavailable${tail.gap.unavailableReason ? `: ${tail.gap.unavailableReason}` : ''}`
    : `Unobserved: about ${number.format(tail.gap.messages)} messages`;
}

/**
 * One row per cluster: what it was, how it ended and why, in words (design 2.5). A failed row carries Retry; a cluster
 * that was not searched says its fix. A tail ends with an "Unobserved" row that states the gap the sample could not see.
 */
export function OutcomeTab({
  clusters,
  refs,
  tail,
  tailing,
  onRetry,
}: Readonly<{
  clusters: readonly SearchClusterEvent[];
  refs: ReadonlyMap<string, SearchClusterRef>;
  tail: SearchTailEvent | null;
  tailing: boolean;
  onRetry: (clusterId: string) => void;
}>) {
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
        accessor: (r) => (r.event ? stateWords(r.event) : ''),
        cell: (r) => (r.event ? <StatusBadge tone={toneOf(r.event)}>{stateWords(r.event)}</StatusBadge> : null),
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
            <Group gap="xs" wrap="nowrap">
              {fix ? <span>{fix}</span> : null}
              <Button size="compact-xs" variant="default" onClick={() => onRetry(r.key)} aria-label={`Retry ${r.name}`}>
                Retry
              </Button>
            </Group>
          );
        },
        kind: 'text',
        priority: 'essential',
      },
    ],
    [onRetry],
  );

  return (
    <DataTable
      variant="static"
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
  );
}
