import { describe, expect, it } from 'vitest';

import { FEATURES } from '../app/features.ts';
import { ARTEMIS_KINDS, ARTEMIS_SYSTEM, KAFKA_KINDS, KAFKA_SYSTEM, RABBITMQ_KINDS, RABBITMQ_SYSTEM } from '../test/wire.ts';
import { navGroups } from './registry.ts';

/**
 * What each system's cluster lists in its sidebar today, before the feature ledger drives it (ADR-0258). The change must
 * leave these lists as they are except where the ledger knows a feature is unavailable on that cluster, so a view that
 * works is never hidden by accident.
 */
function listed(system: { id: string }, kinds: readonly { resourceClass: string }[], views: string[]) {
  return navGroups(
    FEATURES,
    system.id,
    kinds.map((k) => k.resourceClass),
    views,
  ).map((group) => [group.id, group.items.map((item) => item.label)] as const);
}

describe('the sidebar of each system', () => {
  it('lists these views on an Artemis cluster', () => {
    expect(listed(ARTEMIS_SYSTEM, ARTEMIS_KINDS, ['dead-letters', 'transfers'])).toMatchSnapshot();
  });

  it('lists these views on a Kafka cluster', () => {
    expect(listed(KAFKA_SYSTEM, KAFKA_KINDS, ['dead-letters', 'transfers'])).toMatchSnapshot();
  });

  it('lists these views on a RabbitMQ cluster', () => {
    expect(listed(RABBITMQ_SYSTEM, RABBITMQ_KINDS, [])).toMatchSnapshot();
  });
});
