import type { components } from '../../kernel/api/schema.d.ts';

type ClusterDetail = components['schemas']['ClusterDetail'];
type Kind = NonNullable<ClusterDetail['kinds']>[number];

/**
 * The label of a cluster's one destination kind, for a system whose destinations have a name of their own (a Kafka or
 * ActiveMQ Classic topic). Artemis and RabbitMQ keep the role words, and a cluster with several kinds has no one name.
 */
export function destinationKindLabelOf(cluster: ClusterDetail | undefined): Kind['label'] | undefined {
  const systemId = cluster?.system?.id;
  if (!systemId || systemId === 'artemis' || systemId === 'rabbitmq') return undefined;
  const kinds = (cluster?.kinds ?? []).filter((k) => k.resourceClass === 'DESTINATION');
  return kinds.length === 1 ? kinds[0].label : undefined;
}

/** "Queues", "Queues and Topics", "Queues, Topics and Groups": plurals as a sentence's subject. */
export function joinedPlurals(labels: readonly { plural: string }[]): string {
  const plurals = labels.map((l) => l.plural);
  if (plurals.length < 2) return plurals.join('');
  return `${plurals.slice(0, -1).join(', ')} and ${plurals[plurals.length - 1]}`;
}
