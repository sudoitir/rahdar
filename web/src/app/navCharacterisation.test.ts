import { describe, expect, it } from 'vitest';

import { FEATURES } from './features.ts';
import { ledger } from '../test/features.ts';
import { navGroups } from '../kernel/registry.ts';

/**
 * What each system's cluster lists in its sidebar, from a ledger shaped as the server's evaluation shapes it: a feature of
 * another system, or of a kind the system lacks, is not applicable. This was recorded before the ledger drove the sidebar
 * (ADR-0258) and must stay as it was, so a view that works is never hidden by accident.
 */
const SYSTEMS = ['artemis', 'kafka', 'rabbitmq'] as const;
type System = (typeof SYSTEMS)[number];

function listed(system: System) {
  return navGroups(FEATURES, ledger({}, {}, system)).map(
    (group) => [group.id, group.items.map((item) => item.label)] as const,
  );
}

describe('the sidebar of each system', () => {
  it('lists these views on an Artemis cluster', () => {
    expect(listed('artemis')).toMatchSnapshot();
  });

  it('lists these views on a Kafka cluster', () => {
    expect(listed('kafka')).toMatchSnapshot();
  });

  it('lists these views on a RabbitMQ cluster', () => {
    expect(listed('rabbitmq')).toMatchSnapshot();
  });
});
