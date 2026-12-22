import { createElement } from 'react';

import type { Column } from '../../ui/table/index.ts';
import type { SubscriptionView } from './api.ts';
import { StaleBadge } from './subscriptionCells.tsx';

type NodeCell = SubscriptionView['perNode'][number];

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
