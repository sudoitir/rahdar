import { describe, expect, it } from 'vitest';
import { ledger } from '../../test/features.ts';
import { http, HttpResponse } from 'msw';
import { screen, within } from '@testing-library/react';

import { mockKafkaCluster } from '../../test/kafkaCluster.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { KAFKA_KINDS, KAFKA_SYSTEM } from '../../test/wire.ts';
import { messagesFeature, type MessagesSearch } from './feature.ts';

/** The Kafka cluster `k1`, whose ledger says every view not in `declared` does not exist on it. */
function declaring(declared: string[]) {
  const views = ['dead-letters', 'transfers'].filter((v) => !declared.includes(v));
  server.use(
    http.get('*/api/v1/clusters/k1', () =>
      HttpResponse.json({
        id: 'k1',
        name: 'events',
        description: null,
        system: KAFKA_SYSTEM,
        kinds: KAFKA_KINDS,
        topology: { clusterId: 'k1', nodes: [] },
        features: ledger(
          Object.fromEntries(
            views.map((id) => [
              id,
              { state: 'NOT_APPLICABLE', label: 'Dead letters', reason: 'Kafka does not declare it.' },
            ]),
          ),
          {},
          'kafka',
        ),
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
    expect(search({ node: '', filter: '', message: '', page: 1, follow: 'no' })).toEqual({});
    expect(search({ message: 'x'.repeat(513) })).toEqual({});
  });

  it('keeps a message id that is not a number, as its system gave it', () => {
    expect(search({ message: 'ID:host-1234-1:1:1:1:7' })).toEqual({ message: 'ID:host-1234-1:1:1:1:7' });
    expect(search({ message: 'abc' })).toEqual({ message: 'abc' });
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

  it('says it is not on this kind of cluster when the system does not declare it', async () => {
    mockKafkaCluster();
    declaring(['transfers']);
    dlq();
    renderAppAt('/clusters/k1/dead-letters');

    expect(await screen.findByText('Not on this kind of cluster')).toBeInTheDocument();
    expect(within(document.body).queryByRole('link', { name: /Dead letters/ })).not.toBeInTheDocument();
  });
});
