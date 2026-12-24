import { createElement } from 'react';

import { virtualHostOf } from '../../kernel/api/resourceId.ts';
import { rate } from '../../kernel/lanes/readings.ts';
import { BacklogCell } from '../../ui/BacklogCell.tsx';
import { backlogWords } from '../../ui/backlog.ts';
import type { Column } from '../../ui/table/index.ts';
import { destinationOf, type SubscriptionView } from './api.ts';
import { ClockCell, LANE_IN_ROW, LaneCell, LaneScale, NameCell, OwnerCell } from './laneCells.tsx';
import type { Standing } from './standing.ts';

/** How each subscription of the page stands, by its id. */
export type LaneBook = ReadonlyMap<string, Standing>;

/**
 * A subscription read from the start: its name, what comes in, the lane, what goes out, what waits, how it stands, who
 * consumes. `beside` is for the list with a pane open: the lane is shorter, and the rates are the pane's. The destination is said only where it is not the name again.
 */
export function laneColumns(
  book: LaneBook,
  system: string | undefined,
  onBreakdown: (row: SubscriptionView) => void,
  beside = false,
): Column<SubscriptionView>[] {
  const kafka = system === 'kafka';
  const size = beside ? 'narrow' : 'wide';
  // A rate the system does not report is null for every row, and a column of nothing says less than none.
  const withRates =
    !beside && [...book.values()].some(({ reading }) => reading.arriving !== null || reading.leaving !== null);
  // The lane's width in the `ch` the table measures in, 7.5 px at its size.
  const lane = LANE_IN_ROW[size].width / 7.5;
  const of = (r: SubscriptionView) => book.get(r.id);
  const rates = (id: 'in' | 'out', header: string): Column<SubscriptionView> => ({
    id,
    header,
    description: id === 'in' ? 'Messages added a second' : 'Messages acknowledged a second',
    accessor: (r) => {
      const value = id === 'in' ? of(r)?.reading.arriving : of(r)?.reading.leaving;
      return value == null ? '' : rate(value);
    },
    kind: 'number',
    priority: 'high',
  });
  const other = (r: SubscriptionView) => {
    if (system === 'rabbitmq') return virtualHostOf(r.id);
    const destination = destinationOf(r);
    return destination && destination !== r.name ? destination : undefined;
  };
  const missing = (r: SubscriptionView) =>
    !r.clusterWide && r.nodesPresent < r.nodesTotal ? `on ${r.nodesPresent} of ${r.nodesTotal} nodes` : undefined;
  return [
    {
      id: 'subscription',
      header: kafka ? 'Group' : 'Name',
      accessor: (r) =>
        [r.name, other(r) && `on ${other(r)}`, r.durable === false && 'not durable', missing(r)]
          .filter(Boolean)
          .join(' '),
      cell: (r) =>
        createElement(NameCell, {
          name: r.name,
          destination: other(r),
          // It loses what waits in it when its broker restarts.
          fleeting: r.durable === false,
          missing: missing(r),
        }),
      kind: 'text',
      priority: 'essential',
      sortKey: 'name',
      min: 16,
      max: 60,
    },
    ...(withRates ? [rates('in', 'In /s')] : []),
    {
      id: 'lane',
      header: 'Lane',
      head: createElement(LaneScale, { size }),
      description: 'What arrives, what waits, what leaves; each step of the channel is ten times the one before it',
      accessor: () => '',
      cell: (r) => createElement(LaneCell, { reading: of(r)?.reading, size }),
      kind: 'status',
      priority: 'essential',
      min: lane,
      max: lane,
    },
    ...(withRates ? [rates('out', 'Out /s')] : []),
    {
      id: 'backlog',
      header: kafka ? 'Lag' : 'Waiting',
      accessor: (r) => backlogWords(r.backlog),
      cell: (r) =>
        createElement(BacklogCell, { backlog: r.backlog, subject: r.name, onBreakdown: () => onBreakdown(r) }),
      kind: 'number',
      priority: 'essential',
      sortKey: 'depth',
      min: 9,
    },
    {
      id: 'clock',
      header: 'State',
      accessor: (r) => of(r)?.clock.words ?? '',
      cell: (r) => createElement(ClockCell, { clock: of(r)?.clock, trouble: of(r)?.reading.tone === 'warning' }),
      kind: 'status',
      priority: 'essential',
      min: 13.5,
    },
    {
      id: 'consumers',
      header: kafka ? 'Members' : 'Consumers',
      accessor: (r) => r.totalConsumerCount,
      kind: 'number',
      priority: beside ? 'low' : 'high',
      sortKey: 'consumers',
    },
    ...(kafka
      ? []
      : [
          {
            id: 'delivering',
            header: 'In flight',
            description: 'Messages being delivered to consumers now',
            accessor: (r: SubscriptionView) => r.totalDeliveringCount,
            kind: 'number',
            priority: 'low',
            sortKey: 'delivering',
          } satisfies Column<SubscriptionView>,
        ]),
    {
      id: 'owner',
      groupable: true,
      header: 'Owner',
      description: 'The team whose patterns own this subscription',
      accessor: (r) => r.ownerTeam?.name ?? '',
      cell: (r) => createElement(OwnerCell, { team: r.ownerTeam }),
      kind: 'text',
      priority: 'low',
      min: 9,
      max: 14,
      grow: false,
    },
  ];
}
