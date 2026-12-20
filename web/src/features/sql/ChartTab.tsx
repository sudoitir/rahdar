import { useMemo } from 'react';
import { BarChart } from '@mantine/charts';
import { Text } from '@mantine/core';

import { EmptyState } from '../../ui/EmptyState.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { DataTable, type Column } from '../../ui/table/index.ts';
import type { SearchGroupsEvent } from './api.ts';
import classes from './ChartTab.module.css';

const number = new Intl.NumberFormat('en-US');

/** How many groups the bars show; the table below holds them all. */
export const TOP_GROUPS = 20;

interface Group {
  key: string;
  label: string;
  parts: (string | number | null)[];
  count: number;
}

/** A group's key in one line: its parts joined, "(none)" for a null. */
function labelOf(parts: readonly (string | number | null)[]): string {
  return parts.map((p) => (p === null ? '(none)' : String(p))).join(' · ') || 'All messages';
}

/**
 * The answer to a COUNT query: the top groups as bars, then every group in a table (design 2.5). The line above both says
 * what the counts are over, and a capped answer says so with a badge rather than showing a short list as if it were whole.
 */
export function ChartTab({
  groups,
  partial = false,
}: Readonly<{
  groups: SearchGroupsEvent | null;
  /** The read stopped at a cap, was cut short or left a cluster out: every count is a floor, not a total. */
  partial?: boolean;
}>) {
  const rows = useMemo<Group[]>(
    () =>
      (groups?.groups ?? [])
        .map((g, i) => ({
          key: `${i}:${labelOf(g.key)}`,
          label: labelOf(g.key),
          parts: g.key,
          count: g.count,
        }))
        // The bars and the table list the groups the same way: the biggest first.
        .sort((a, b) => b.count - a.count),
    [groups],
  );
  const atLeast = partial || Boolean(groups?.capped);
  const columns = useMemo<Column<Group>[]>(() => {
    const names = groups?.columns ?? [];
    return [
      ...names.map<Column<Group>>((name, at) => ({
        id: `g${at}`,
        header: name,
        accessor: (r) => r.parts[at] ?? '(none)',
        kind: 'identifier',
        priority: at === 0 ? 'essential' : 'high',
      })),
      {
        id: 'count',
        header: atLeast ? 'Count (at least)' : 'Count',
        accessor: (r) => (atLeast ? `≥ ${number.format(r.count)}` : r.count),
        kind: 'number',
        priority: 'essential',
      },
    ];
  }, [groups, atLeast]);

  if (!groups) {
    return <EmptyState kind="empty" title="Counting" description="The groups appear here as clusters answer." />;
  }
  const top = [...rows].sort((a, b) => b.count - a.count).slice(0, TOP_GROUPS);
  return (
    <div className={classes.chart}>
      <div className={classes.line}>
        <Text size="sm" c="var(--as-text-dimmed)">
          {`Counted over ${number.format(groups.countedOver)} messages examined.`}
        </Text>
        {partial ? (
          <>
            <StatusBadge tone="warning">Partial</StatusBadge>
            <Text size="sm">Counts cover only the rows read, so each is at least its figure.</Text>
          </>
        ) : null}
        {groups.capped ? (
          <>
            <StatusBadge tone="warning">Group cap reached</StatusBadge>
            <Text size="sm">{`Showing the first ${number.format(rows.length)} groups.`}</Text>
          </>
        ) : null}
      </div>
      {top.length > 0 ? (
        <BarChart
          h={Math.max(120, top.length * 22)}
          data={top}
          dataKey="label"
          orientation="vertical"
          series={[{ name: 'count', label: 'Count', color: 'var(--as-series-single)' }]}
          withTooltip
          gridAxis="x"
          gridProps={{ stroke: 'var(--as-chart-grid)' }}
          yAxisProps={{ width: 140, interval: 0 }}
          // A tick is a position on the axis, not a floor: the "at least" is in the title and the values.
          xAxisProps={{ tickFormatter: (v: number) => number.format(v) }}
          valueFormatter={(v) => (atLeast ? `≥ ${number.format(v)}` : number.format(v))}
          xAxisLabel={atLeast ? 'Count (at least)' : 'Count'}
          barProps={{ isAnimationActive: false }}
        />
      ) : null}
      <DataTable
        label="Counts per group"
        storageKey="sql.groups"
        columns={columns}
        data={rows}
        rowKey={(r) => r.key}
        empty={
          <EmptyState kind="empty" title="No groups" description="No message matched, so there is nothing to count." />
        }
        height={{ maxRows: 12 }}
      />
    </div>
  );
}
