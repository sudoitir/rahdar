import { createElement } from 'react';

import { BacklogCell } from '../../ui/BacklogCell.tsx';
import { backlogWords } from '../../ui/backlog.ts';
import { kindColumn, MiddleTruncate, type Column } from '../../ui/table/index.ts';
import { virtualHostOf } from '../../kernel/api/resourceId.ts';
import { destinationOf, routingTypeOf, type SubscriptionView } from './api.ts';
import { OwnerChip } from '../../kernel/auth/OwnerChip.tsx';
import { NoDestination, StaleBadge } from './subscriptionCells.tsx';

type NodeCell = SubscriptionView['perNode'][number];

/** The state cell: blank while running, so a healthy grid stays quiet. */
export function pausedLabel(r: SubscriptionView): string {
  if (!r.paused) return '';
  return r.perNode.every((n) => n.paused) ? 'paused' : 'paused on some nodes';
}

/**
 * The subscriptions grid's columns. The destination and the subscription name identify a row and are never hidden;
 * depth, consumers and the state go next, and the secondary counts are the first to be hidden when
 * the table is narrow.
 *
 * Every column fits a 1280 px window beside the expanded navigation (ADR-0164), so the columns are
 * compact rather than hidden: a count is as wide as its figures, its header a short label with the full
 * name on hover, and a routing type is in lower case, the way the destination picker writes it. `onBreakdown`
 * opens the backlog by partition, offered from the backlog figure of a row whose system has one.
 */
export function subscriptionColumns(
  onBreakdown?: (row: SubscriptionView) => void,
  system?: string,
): Column<SubscriptionView>[] {
  // A group on a topic is not an Artemis queue: the row is the group, the topic, the lag and the members.
  if (system === 'kafka') return kafkaGroupTopicColumns(onBreakdown);
  // A RabbitMQ queue lives in a virtual host, not under a destination, and has no routing type: the same name can
  // exist in two virtual hosts, so the host is what tells the rows apart.
  const rabbit = system === 'rabbitmq';
  const columns: Column<SubscriptionView>[] = [
    rabbit
      ? {
          id: 'vhost',
          header: 'Virtual host',
          accessor: (r) => virtualHostOf(r.id),
          kind: 'identifier',
          priority: 'essential',
          min: 12,
          max: 24,
          grow: false,
        }
      : {
          id: 'destination',
          header: 'Destination',
          // A queue bound to no destination (ActiveMQ Classic) shows the table's missing-value mark, never a word that
          // reads as a destination's name ("None"); a screen reader hears "No destination".
          accessor: (r) => destinationOf(r) || '—',
          // A custom cell skips the identifier column's middle truncation, so a destination keeps it here.
          cell: (r) => {
            const destination = destinationOf(r);
            return destination ? createElement(MiddleTruncate, { text: destination }) : createElement(NoDestination);
          },
          kind: 'identifier',
          priority: 'essential',
          sortKey: 'destination',
        },
    {
      id: 'subscription',
      header: 'Subscription',
      accessor: (r) => r.name,
      kind: 'identifier',
      priority: 'essential',
      sortKey: 'name',
    },
    kindColumn<SubscriptionView>(),
    {
      id: 'owner',
      header: 'Owner',
      description: 'The team whose patterns own this subscription',
      accessor: (r) => r.ownerTeam?.name ?? '',
      cell: (r) => createElement(OwnerChip, { team: r.ownerTeam }),
      kind: 'status',
      badge: true,
      // A team name fits in nine characters; any wider and the row would push a column out at 1280 px.
      max: 9,
      priority: 'high',
    },
    {
      id: 'routingType',
      header: 'Type',
      accessor: (r) => routingTypeOf(r).toLowerCase(),
      kind: 'status',
      priority: 'low',
      description: 'Routing type: anycast delivers each message to one consumer, multicast to all of them',
    },
    {
      id: 'backlog',
      header: 'Backlog',
      description:
        'Messages waiting in the subscription. ≈ marks an estimate, and Unavailable says why the figure could not be read',
      accessor: (r) => backlogWords(r.backlog),
      cell: (r) =>
        createElement(BacklogCell, {
          backlog: r.backlog,
          subject: r.name,
          onBreakdown: onBreakdown && (() => onBreakdown(r)),
        }),
      kind: 'number',
      priority: 'high',
      sortKey: 'depth',
    },
    {
      id: 'consumers',
      header: 'Consumers',
      short: 'Cons.',
      description: 'Consumers attached, on every node',
      accessor: (r) => r.totalConsumerCount,
      kind: 'number',
      priority: 'high',
      sortKey: 'consumers',
    },
    {
      id: 'delivering',
      header: 'Delivering',
      short: 'Deliv.',
      description: 'Messages being delivered to consumers now',
      accessor: (r) => r.totalDeliveringCount,
      kind: 'number',
      priority: 'low',
      sortKey: 'delivering',
    },
    {
      id: 'scheduled',
      header: 'Scheduled',
      short: 'Sched.',
      description: 'Messages held for a later delivery time',
      accessor: (r) => r.totalScheduledCount,
      kind: 'number',
      priority: 'low',
      sortKey: 'scheduled',
    },
    {
      id: 'durable',
      header: 'Durable',
      accessor: (r) => (r.durable ? 'yes' : 'no'),
      kind: 'status',
      priority: 'low',
    },
    {
      // A paused subscription looks identical to an idle one by depth alone: it has a backlog and no
      // throughput, which is also what a broken consumer looks like. Carried in words, and blank
      // when there is nothing to say, so a healthy grid stays quiet.
      id: 'paused',
      header: 'State',
      accessor: pausedLabel,
      kind: 'status',
      priority: 'high',
    },
    {
      id: 'nodes',
      header: 'Nodes',
      accessor: (r) => `${r.nodesPresent}/${r.nodesTotal}`,
      kind: 'number',
      priority: 'high',
    },
  ];
  // Neither a RabbitMQ nor an ActiveMQ Classic queue has a routing type: a column that is blank on every row is left out.
  return rabbit || system === 'activemq' ? columns.filter((c) => c.id !== 'routingType') : columns;
}

/** Groups on topics: no routing type, durability or pause. Lag keeps the backlog's estimate and unavailable states. */
function kafkaGroupTopicColumns(onBreakdown?: (row: SubscriptionView) => void): Column<SubscriptionView>[] {
  return [
    {
      id: 'group',
      header: 'Group',
      accessor: (r) => r.name,
      kind: 'identifier',
      priority: 'essential',
      sortKey: 'name',
    },
    {
      id: 'topic',
      header: 'Topic',
      accessor: (r) => destinationOf(r),
      kind: 'identifier',
      priority: 'essential',
      sortKey: 'destination',
    },
    {
      id: 'lag',
      header: 'Lag',
      description:
        'Records the group has not read on this topic. ≈ marks an estimate, and Unavailable says why the figure could not be read',
      accessor: (r) => backlogWords(r.backlog),
      cell: (r) =>
        createElement(BacklogCell, {
          backlog: r.backlog,
          subject: r.name,
          onBreakdown: onBreakdown && (() => onBreakdown(r)),
        }),
      kind: 'number',
      priority: 'high',
      sortKey: 'depth',
    },
    {
      id: 'members',
      header: 'Members',
      description: 'Members assigned to the group',
      accessor: (r) => r.totalConsumerCount,
      kind: 'number',
      priority: 'high',
      sortKey: 'consumers',
    },
  ];
}

/**
 * The per-node breakdown of one subscription, in the drawer. The node is never hidden; a node whose figures
 * are from an older scrape says so in words, in a column of its own.
 */
export function subscriptionNodeColumns(): Column<NodeCell>[] {
  return [
    { id: 'node', header: 'Node', accessor: (n) => n.nodeName, kind: 'identifier', priority: 'essential' },
    { id: 'depth', header: 'Depth', accessor: (n) => n.messageCount, kind: 'number', priority: 'high' },
    { id: 'consumers', header: 'Consumers', accessor: (n) => n.consumerCount, kind: 'number', priority: 'high' },
    { id: 'delivering', header: 'Delivering', accessor: (n) => n.deliveringCount, kind: 'number', priority: 'high' },
    { id: 'scheduled', header: 'Scheduled', accessor: (n) => n.scheduledCount, kind: 'number', priority: 'high' },
    {
      id: 'freshness',
      header: 'Figures',
      accessor: (n) => (n.stale ? 'stale' : 'current'),
      cell: (n) => (n.stale ? createElement(StaleBadge) : 'current'),
      kind: 'status',
      priority: 'high',
      badge: true,
    },
  ];
}
