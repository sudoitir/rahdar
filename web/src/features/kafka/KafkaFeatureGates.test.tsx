import { describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';

import { cursorPaged, paged } from '../../kernel/api/paging.ts';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { mockKafkaCluster } from '../../test/kafkaCluster.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import type { PartitionRow } from './placement.ts';

const TOPIC_CONFIG = {
  internal: false,
  entries: [
    {
      name: 'retention.ms',
      value: '604800000',
      source: 'TOPIC',
      defaultValue: '604800000',
      readOnly: false,
      sensitive: false,
    },
  ],
};
const BROKER_CONFIG = {
  broker: '1',
  clusterDefault: false,
  entries: [{ name: 'message.max.bytes', value: '1048588', source: 'CLUSTER', readOnly: false }],
};
const GROUP = {
  id: 'billing',
  type: 'classic',
  state: 'EMPTY',
  readOnly: null,
  members: [],
  sampledAt: new Date().toISOString(),
  topics: [],
};
const PARTITION: PartitionRow = {
  topic: 'orders',
  partition: 0,
  leader: 1,
  replicas: [2, 1],
  inSyncReplicas: [1],
  offlineReplicas: [2],
  logStartOffset: 10,
  logEndOffset: 40,
  sizeBytes: 100,
  replicasOnBroker: [],
  preferredLeader: false,
  eligibleLeaderReplicas: null,
  localLogStartOffset: null,
  tieredOffset: null,
  tieredOffsetReason: null,
  logDirsUnavailable: null,
};

function serve(feature: string, state: 'AVAILABLE' | 'UNAVAILABLE' | 'UNKNOWN') {
  mockKafkaCluster(['*'], { [feature]: state });
  server.use(
    http.get('*/api/v1/clusters/k1/kafka/topics/orders/config', () => HttpResponse.json(TOPIC_CONFIG)),
    http.get('*/api/v1/clusters/k1/kafka/brokers/1/config', () => HttpResponse.json(BROKER_CONFIG)),
    http.get('*/api/v1/clusters/k1/kafka/groups/billing', () => HttpResponse.json(GROUP)),
    http.get('*/api/v1/clusters/k1/kafka/replication', () => HttpResponse.json(cursorPaged([PARTITION]))),
    http.get('*/api/v1/clusters/k1/kafka/reassignments', () => HttpResponse.json(paged([]))),
  );
}

const STATES = [
  ['AVAILABLE', true],
  ['UNKNOWN', true],
  ['UNAVAILABLE', false],
] as const;

describe.each(STATES)('a Kafka control whose feature is %s', (state, offered) => {
  const check = (control: () => HTMLElement | null) =>
    offered ? expect(control()).toBeInTheDocument() : expect(control()).not.toBeInTheDocument();

  it('offers a topic configuration change only when the cluster can alter configuration', async () => {
    serve(FEATURE.kafkaConfigManage, state);
    renderAppAt('/clusters/k1/kafka/topics/orders/config');

    const grid = await screen.findByRole('grid', { name: 'Topic configuration' });
    expect(await within(grid).findByText('retention.ms')).toBeInTheDocument();
    await waitFor(() => check(() => within(grid).queryByRole('button', { name: 'Change retention.ms' })));
    check(() => screen.queryByRole('button', { name: 'Review changes' }));
    check(() => screen.queryByText('The value in force, and where it comes from.'));
    if (!offered) {
      expect(screen.getByText(/This cluster does not allow changes/)).toBeInTheDocument();
      expect(screen.getByRole('link', { name: 'Supported features' })).toBeInTheDocument();
    }
  });

  it('offers a broker configuration change only when the cluster can alter configuration', async () => {
    serve(FEATURE.kafkaConfigManage, state);
    renderAppAt('/clusters/k1/kafka/brokers/1/config');

    const grid = await screen.findByRole('grid', { name: 'Broker configuration' });
    expect(await within(grid).findByText('message.max.bytes')).toBeInTheDocument();
    await waitFor(() => check(() => within(grid).queryByRole('button', { name: 'Change message.max.bytes' })));
    check(() => screen.queryByRole('button', { name: 'Add a setting' }));
  });

  it('offers deleting a consumer group only when the cluster can delete one', async () => {
    serve(FEATURE.kafkaGroupsDelete, state);
    renderAppAt('/clusters/k1/kafka/groups/billing');

    await screen.findByRole('button', { name: 'Reset offsets…' });
    await waitFor(() => check(() => screen.queryByRole('button', { name: 'Delete group' })));
  });

  it('offers electing preferred leaders only when the cluster can elect them', async () => {
    serve(FEATURE.kafkaPreferredElection, state);
    renderAppAt('/clusters/k1/kafka/replication');

    await screen.findByRole('grid', { name: 'Partitions out of sync' });
    await waitFor(() => check(() => screen.queryByRole('button', { name: 'Elect preferred leaders' })));
    expect(screen.getByRole('button', { name: 'Reassign partition' })).toBeInTheDocument();
  });

  it('offers reassigning and the moves in progress only when the cluster can reassign', async () => {
    serve(FEATURE.kafkaReassignment, state);
    renderAppAt('/clusters/k1/kafka/replication');

    await screen.findByRole('grid', { name: 'Partitions out of sync' });
    await waitFor(() => check(() => screen.queryByRole('button', { name: 'Reassign partition' })));
    check(() => screen.queryByRole('region', { name: 'Replica moves in progress' }));
    expect(screen.getByRole('button', { name: 'Elect preferred leaders' })).toBeInTheDocument();
  });
});
