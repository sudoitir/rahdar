import { createElement } from 'react';

import { useClusterSlot } from '../../kernel/shell/useClusterSlot.ts';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import type { Column } from '../../ui/table/index.ts';
import type { DeadLetterDestination } from './api.ts';
import { originWords, redrivenWords, sourceWords } from './kafkaDeadLetterWords.ts';
import { formatNumber } from '../../ui/number.ts';

/** What other features offer on a dead-letter topic's row, such as re-driving it. */
function RowActions({ clusterId, destination }: Readonly<{ clusterId: string; destination: DeadLetterDestination }>) {
  const slots = useClusterSlot('dead-letters.actions', clusterId);
  return slots.map(({ id, Component }) => <Component key={id} clusterId={clusterId} destination={destination} />);
}

/**
 * The Kafka dead-letter topics' columns: the topic, who named it and by which naming rule, the topics whose records land on it, how many it holds
 * and how far a re-drive has gone. Everything the broker or an operator said is in words, and an unknown depth is
 * "Not known", never 0.
 */
export function kafkaDeadLetterColumns(clusterId: string): Column<DeadLetterDestination>[] {
  return [
    { id: 'topic', header: 'Dead-letter topic', accessor: (d) => d.name, kind: 'identifier', priority: 'essential' },
    {
      id: 'source',
      header: 'Named by',
      accessor: sourceWords,
      cell: (d) => <StatusBadge tone="neutral">{sourceWords(d)}</StatusBadge>,
      kind: 'status',
      badge: true,
      priority: 'high',
    },
    {
      id: 'rule',
      header: 'Naming rule',
      description: 'The pattern that matched the topic’s name',
      accessor: (d) => d.rule ?? 'None',
      kind: 'identifier',
      priority: 'low',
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
      accessor: (d) => (d.depth == null ? 'Not known' : formatNumber(d.depth)),
      kind: 'number',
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
      min: 24,
      priority: 'essential',
    },
  ];
}
