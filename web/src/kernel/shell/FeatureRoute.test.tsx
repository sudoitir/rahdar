import { describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen } from '@testing-library/react';

import { ledger } from '../../test/features.ts';
import { mockKafkaCluster } from '../../test/kafkaCluster.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { KAFKA_KINDS, KAFKA_SYSTEM } from '../../test/wire.ts';

function kafka(states: Parameters<typeof ledger>[0], over: Parameters<typeof ledger>[1] = {}) {
  mockKafkaCluster();
  server.use(
    http.get('*/api/v1/clusters/k1', () =>
      HttpResponse.json({
        id: 'k1',
        name: 'events',
        description: null,
        system: KAFKA_SYSTEM,
        kinds: KAFKA_KINDS,
        topology: { clusterId: 'k1', nodes: [] },
        features: ledger(states, over, 'kafka'),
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

const SCHEMAS = {
  'kafka.schemas': {
    label: 'Schemas',
    state: 'UNAVAILABLE',
    reason: 'No schema registry is configured.',
    remedy: { kind: 'CONFIGURATION', text: 'Give Rahdar the registry address.' },
  },
} as const;

describe('a view the cluster cannot do', () => {
  it('names the view, says why, and leads to its row in Supported features', async () => {
    kafka(SCHEMAS);
    renderAppAt('/clusters/k1/kafka/schemas');

    expect(await screen.findByRole('heading', { level: 1, name: 'Schemas' })).toBeInTheDocument();
    expect(screen.getByText('Not on this cluster')).toBeInTheDocument();
    expect(screen.getByText('No schema registry is configured.')).toBeInTheDocument();
    expect(screen.getByText('Give Rahdar the registry address.')).toBeInTheDocument();
    const open = screen.getByRole('link', { name: 'Open Supported features' });
    expect(open).toHaveAttribute('href', expect.stringContaining('feature=kafka.schemas'));
    // The page's one action leads, filled, as on every page that is missing something.
    expect(open).toHaveAttribute('data-variant', 'filled');
  });

  it('leads whoever may change the connection to the Connect endpoint when Connect is not available', async () => {
    kafka({
      'kafka.connectors': {
        label: 'Kafka Connect',
        state: 'UNAVAILABLE',
        reason: 'No Kafka Connect endpoint is registered for this cluster.',
        remedy: null,
      },
    });
    renderAppAt('/clusters/k1/kafka/connect');

    expect(await screen.findByText('No Kafka Connect endpoint is registered for this cluster.')).toBeInTheDocument();
    expect(await screen.findByRole('link', { name: 'Register or change the Connect endpoint' })).toHaveAttribute(
      'href',
      expect.stringContaining('tab=clusters-connection'),
    );
  });

  it('is not listed in the sidebar', async () => {
    kafka(SCHEMAS);
    renderAppAt('/clusters/k1/kafka/schemas');

    await screen.findByText('Not on this cluster');
    expect(screen.queryByRole('link', { name: 'Schemas' })).not.toBeInTheDocument();
  });

  it('keeps a view the broker refuses the account, listed and with the reason over it', async () => {
    kafka({ 'kafka.schemas': { label: 'Schemas', state: 'REFUSED', reason: 'The account may not read them.' } });
    renderAppAt('/clusters/k1/kafka/schemas');

    expect(await screen.findByText('The account may not read them.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Schemas' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'See what to grant' })).toHaveAttribute(
      'href',
      expect.stringContaining('feature=kafka.schemas'),
    );
    expect(screen.queryByText('Not on this cluster')).not.toBeInTheDocument();
  });

  it('shows the view when the cluster has not established it yet', async () => {
    kafka({ 'kafka.schemas': { label: 'Schemas', state: 'UNKNOWN' } });
    renderAppAt('/clusters/k1/kafka/schemas');

    expect(await screen.findByRole('link', { name: 'Schemas' })).toBeInTheDocument();
    expect(screen.queryByText('Not on this cluster')).not.toBeInTheDocument();
  });

  it('withholds the remedy from someone who may not see the connection', async () => {
    kafka(SCHEMAS, { redacted: true });
    renderAppAt('/clusters/k1/kafka/schemas');

    expect(await screen.findByText('Not on this cluster')).toBeInTheDocument();
  });
});
