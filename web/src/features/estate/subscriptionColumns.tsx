import { Link } from '@tanstack/react-router';

import { nameOf } from '../../kernel/api/resourceId.ts';
import { BacklogCell } from '../../ui/BacklogCell.tsx';
import { backlogWords } from '../../ui/backlog.ts';
import linkClasses from '../../ui/InlineLink.module.css';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { kindColumn, MiddleTruncate, type Column } from '../../ui/table/index.ts';
import type { EstateSubscription } from './api.ts';

/** A cluster's name as a link to the cluster. */
const clusterLink = (id: string, name: string) => (
  <Link to={`/clusters/${id}`} className={linkClasses.link}>
    {name}
  </Link>
);

/** Figures older than the last scrape, or from fewer nodes than the cluster has: the cluster's brokers did not all answer. */
export function freshnessOf(row: EstateSubscription): 'current' | 'stale' | 'partial' {
  const { perNode, nodesPresent, nodesTotal } = row.subscription;
  if (perNode.some((n) => n.stale)) return 'stale';
  return nodesPresent < nodesTotal ? 'partial' : 'current';
}

/** The estate-wide subscriptions: each row says which cluster it is on, in that cluster's own kind label. */
export function estateSubscriptionColumns(
  onBreakdown?: (row: EstateSubscription) => void,
): Column<EstateSubscription>[] {
  return [
    {
      id: 'cluster',
      groupable: true,
      header: 'Cluster',
      accessor: (r) => r.cluster.name,
      cell: (r) => clusterLink(r.cluster.id, r.cluster.name),
      kind: 'identifier',
      priority: 'essential',
      sortKey: 'cluster',
    },
    {
      id: 'name',
      header: 'Name',
      accessor: (r) => r.subscription.name,
      cell: (r) => (
        <Link
          to={`/clusters/${r.cluster.id}/subscriptions`}
          search={{ subscription: r.subscription.id }}
          className={linkClasses.link}
        >
          <MiddleTruncate text={r.subscription.name} />
        </Link>
      ),
      kind: 'identifier',
      priority: 'essential',
      sortKey: 'name',
    },
    // Wide enough for its longest word, "Classic queue".
    { ...kindColumn<EstateSubscription>((r) => r.subscription.kindLabel), min: 12 },
    {
      id: 'destination',
      groupable: true,
      header: 'Destination',
      accessor: (r) => nameOf(r.subscription.destination),
      kind: 'identifier',
      priority: 'high',
      sortKey: 'destination',
    },
    {
      id: 'backlog',
      header: 'Backlog',
      description:
        'Messages waiting in the subscription. ≈ marks an estimate, and Unavailable says why the figure could not be read',
      accessor: (r) => backlogWords(r.subscription.backlog),
      cell: (r) => (
        <BacklogCell
          backlog={r.subscription.backlog}
          subject={r.subscription.name}
          onBreakdown={onBreakdown && (() => onBreakdown(r))}
        />
      ),
      kind: 'number',
      priority: 'high',
      sortKey: 'depth',
    },
    {
      id: 'consumers',
      header: 'Consumers',
      short: 'Cons.',
      description: 'Consumers attached, on every node',
      accessor: (r) => r.subscription.totalConsumerCount,
      kind: 'number',
      priority: 'high',
      sortKey: 'consumers',
    },
    {
      id: 'state',
      header: 'State',
      accessor: (r) => (r.subscription.paused ? 'paused' : ''),
      kind: 'status',
      priority: 'high',
    },
    {
      // The figures of a cluster whose brokers did not answer are the last ones heard, and say so in words.
      id: 'figures',
      header: 'Figures',
      accessor: freshnessOf,
      cell: (r) => {
        const freshness = freshnessOf(r);
        return freshness === 'current' ? 'current' : <StatusBadge tone="warning">{freshness}</StatusBadge>;
      },
      kind: 'status',
      badge: true,
      priority: 'high',
    },
  ];
}
