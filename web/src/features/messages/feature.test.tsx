import { describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, within } from '@testing-library/react';

import { mockKafkaCluster } from '../../test/kafkaCluster.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { KAFKA_KINDS, KAFKA_SYSTEM } from '../../test/wire.ts';
import { messagesFeature, type MessagesSearch } from './feature.ts';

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

const search = (raw: Record<string, unknown>): MessagesSearch => {
  const route = messagesFeature.routes?.cluster?.[0];
  const options = route?.options as { validateSearch: (raw: Record<string, unknown>) => MessagesSearch };
  return options.validateSearch(raw);
};

describe('the messages view address', () => {
  it('keeps a page, a numeric message and the browse address, and drops what it cannot read', () => {
    expect(
      search({
        node: 'n1',
        filter: 'x',
        message: 42,
        page: '3.7',
        partition: 1,
        from: 'offset',
        value: '9',
        follow: 'true',
      }),
    ).toMatchObject({
      node: 'n1',
      filter: 'x',
      message: '42',
      page: 3,
      partition: 1,
      from: 'offset',
      value: '9',
      follow: true,
    });
    expect(search({ node: '', filter: '', message: 'abc', page: 1, follow: 'no' })).toEqual({});
  });
});

describe('the dead-letter view as a view the system declares (ADR-0244)', () => {
  const dlq = () =>
    server.use(
      http.get('*/api/v1/clusters/k1/dead-letters', () =>
        HttpResponse.json({ destinations: [], settingsAvailable: true }),
      ),
      http.get('*/api/v1/clusters/k1/dead-letters/suggestions', () => HttpResponse.json([])),
      http.get('*/api/v1/clusters/k1/dead-letters/mappings', () => HttpResponse.json([])),
    );

  it('opens on a cluster that declares it, and is listed in its navigation', async () => {
    mockKafkaCluster();
    dlq();
    renderAppAt('/clusters/k1/dead-letters');

    expect(await screen.findByRole('heading', { level: 1, name: 'Dead letters' })).toBeInTheDocument();
    expect(await screen.findAllByRole('link', { name: /Dead letters/ })).not.toHaveLength(0);
  });

  it('is the not-found page on a cluster that does not declare it', async () => {
    mockKafkaCluster();
    declaring(['transfers']);
    dlq();
    renderAppAt('/clusters/k1/dead-letters');

    const page = await screen.findByRole('heading', { level: 1, name: 'Page not found' });
    expect(page).toBeInTheDocument();
    expect(within(document.body).queryByRole('heading', { name: 'Dead letters' })).not.toBeInTheDocument();
  });
});
