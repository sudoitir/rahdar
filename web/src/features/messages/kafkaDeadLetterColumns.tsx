import { createElement } from 'react';

import { nameOf } from '../../kernel/api/resourceId.ts';
import { useClusterSlot } from '../../kernel/shell/useClusterSlot.ts';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import type { Column } from '../../ui/table/index.ts';
import type { DeadLetterDestination } from './api.ts';

const SOURCE_WORDS = { broker: 'Declared by the broker', operator: 'Mapped by an operator' } as const;

/** How far a re-drive has gone, per partition; a topic nobody has re-driven says so. */
export function redrivenWords(destination: DeadLetterDestination): string {
  if (destination.redrivenThrough.length === 0) return 'Not re-driven yet';
  return destination.redrivenThrough
    .map((p) => `partition ${p.partition} to offset ${p.offset.toLocaleString()}`)
    .join(', ');
}

/** The topics whose records land here, by name; none known is said, not left blank. */
export function originWords(destination: DeadLetterDestination): string {
  return destination.origins.length === 0 ? 'None known' : destination.origins.map(nameOf).join(', ');
}

/** What other features offer on a dead-letter topic's row, such as re-driving it. */
function RowActions({ clusterId, destination }: Readonly<{ clusterId: string; destination: DeadLetterDestination }>) {
  const slots = useClusterSlot('dead-letters.actions', clusterId);
  return slots.map(({ id, Component }) => <Component key={id} clusterId={clusterId} destination={destination} />);
}

/**
 * The Kafka dead-letter topics' columns: the topic, who named it, the topics whose records land on it, how many it holds
 * and how far a re-drive has gone. Everything the broker or an operator said is in words, and an unknown depth is
 * "Not known", never 0.
 */
export function kafkaDeadLetterColumns(clusterId: string): Column<DeadLetterDestination>[] {
  return [
    { id: 'topic', header: 'Dead-letter topic', accessor: (d) => d.name, kind: 'identifier', priority: 'essential' },
    {
      id: 'source',
      header: 'Named by',
      accessor: (d) => SOURCE_WORDS[d.source],
      cell: (d) => createElement(StatusBadge, { tone: 'neutral', children: SOURCE_WORDS[d.source] }),
      kind: 'status',
      badge: true,
      priority: 'high',
    },
    {
      id: 'origins',
      header: 'Origins',
      description: 'The topics whose records land on this one',
      accessor: originWords,
      kind: 'text',
      priority: 'high',
    },
    {
      id: 'depth',
      header: 'Records',
      accessor: (d) => (d.depth == null ? 'Not known' : d.depth.toLocaleString()),
      kind: 'text',
      priority: 'high',
    },
    {
      id: 'redriven',
      header: 'Re-driven through',
      description: 'Per partition, the offset up to which a re-drive has copied. Records are never removed.',
      accessor: redrivenWords,
      kind: 'text',
      priority: 'low',
    },
    {
      id: 'actions',
      header: 'Actions',
      accessor: () => 'Re-drive Copy',
      cell: (d) => createElement(RowActions, { clusterId, destination: d }),
      kind: 'status',
      min: 22,
      priority: 'essential',
    },
  ];
}
