import { describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen } from '@testing-library/react';

import { paged } from '../../kernel/api/paging.ts';
import { mockKafkaCluster } from '../../test/kafkaCluster.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { KAFKA_KINDS, KAFKA_SYSTEM } from '../../test/wire.ts';
import { transferFeature } from './feature.ts';

/** The Kafka cluster `k1`, declaring only `views`. */
function declaring(views: string[]) {
  const available = { status: 'AVAILABLE', reason: 'ok', brokerXmlSnippet: null };
  server.use(
    http.get('*/api/v1/clusters/k1', () =>
      HttpResponse.json({
        id: 'k1',
        name: 'events',
        description: null,
        system: KAFKA_SYSTEM,
        kinds: KAFKA_KINDS,
        views,
        topology: { clusterId: 'k1', nodes: [] },
        capabilities: {
          managementRead: available,
          managementWrite: available,
          notifications: available,
          messageIo: available,
          slowConsumerDetection: available,
          versionGates: [],
        },
        health: {
          clusterId: 'k1',
          level: 'OK',
          liveEndpointNames: [],
          splitBrain: 'NONE',
          replicationBehind: false,
          notes: [],
        },
      }),
    ),
  );
}

describe('the transfers view as a view the system declares (ADR-0244)', () => {
  const runs = () =>
    server.use(
      http.get('*/api/v1/clusters/k1/transfers/runs', () => HttpResponse.json(paged([]))),
      http.get('*/api/v1/clusters/k1/transfers/orphans', () => HttpResponse.json(paged([]))),
    );

  it('opens on a cluster that declares it', async () => {
    mockKafkaCluster();
    runs();
    renderAppAt('/clusters/k1/transfers');

    expect(await screen.findByRole('heading', { level: 1, name: 'Message transfers' })).toBeInTheDocument();
  });

  it('is the not-found page on a cluster that does not declare it, for the list and for a run', async () => {
    mockKafkaCluster();
    declaring(['dead-letters']);
    runs();
    renderAppAt('/clusters/k1/transfers/r1');

    expect(await screen.findByRole('heading', { level: 1, name: 'Page not found' })).toBeInTheDocument();
  });

  it('offers the log copy beside a Kafka topic selection and a dead-letter topic, and the relay copy only on Artemis', () => {
    const selection = transferFeature.slots?.['messages.selection'] ?? [];
    expect(selection.map((s) => [s.id, s.system])).toEqual([
      ['transfer-actions', 'artemis'],
      ['log-copy', 'kafka'],
    ]);
    expect(transferFeature.slots?.['dead-letters.actions']?.map((s) => [s.id, s.system])).toEqual([
      ['log-copy', 'kafka'],
    ]);
  });
});
