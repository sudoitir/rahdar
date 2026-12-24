import { createElement } from 'react';

import { kindColumn, type Column } from '../../ui/table/index.ts';
import type { DeadLetterSubscription } from './api.ts';
import { SubscriptionLink } from './cells.tsx';
import { formatNumber } from '../../ui/number.ts';

/** One dead-letter subscription as a row: the subscription, the destination it is dead-lettered from, and its depth. */
export interface DeadLetterRow {
  destination: string;
  kind: string;
  subscription: DeadLetterSubscription;
}

/**
 * The depth the nodes reported. Null is unknown, never zero. A total that leaves some nodes out says so,
 * because those nodes are not counted as empty.
 */
export function deadLetterDepth(subscription: DeadLetterSubscription): string | number {
  if (subscription.totalDepth == null) return 'Unknown';
  if (subscription.unknownDepthNodes > 0) {
    const nodes = subscription.unknownDepthNodes === 1 ? '1 node' : `${subscription.unknownDepthNodes} nodes`;
    return `${formatNumber(subscription.totalDepth)} (${nodes} unknown)`;
  }
  return subscription.totalDepth;
}

/** A dead-letter purpose as words, in sentence case. */
export function purposeWords(purpose: string): string {
  const words = purpose.replaceAll('-', ' ');
  return words.charAt(0).toUpperCase() + words.slice(1);
}

/** The dead-letter grid's columns. The subscription identifies a row and is never hidden. */
export function deadLetterColumns(clusterId: string): Column<DeadLetterRow>[] {
  return [
    {
      id: 'subscription',
      header: 'Subscription',
      accessor: (r) => r.subscription.name,
      cell: (r) => createElement(SubscriptionLink, { clusterId, subscriptionName: r.subscription.name }),
      kind: 'identifier',
      priority: 'essential',
    },
    { id: 'destination', header: 'Destination', accessor: (r) => r.destination, kind: 'identifier', priority: 'high' },
    // Wide enough for its longest word, "Classic queue".
    { ...kindColumn<DeadLetterRow>((r) => r.subscription.kindLabel), min: 12 },
    // The broker's purpose in words: "dead-letter" reads "Dead letter".
    { id: 'purpose', header: 'Purpose', accessor: (r) => purposeWords(r.kind), kind: 'status', priority: 'low' },
    {
      id: 'depth',
      header: 'Messages',
      accessor: (r) => deadLetterDepth(r.subscription),
      kind: 'number',
      priority: 'essential',
    },
    { id: 'nodes', header: 'Nodes', accessor: (r) => r.subscription.perNode.length, kind: 'number', priority: 'high' },
  ];
}
