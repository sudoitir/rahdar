import { describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen } from '@testing-library/react';

import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { ConnectionSection } from './ClusterSettings.tsx';

describe('A cluster the clusters file declares', () => {
  it('shows its connection as facts, with nothing to edit or save', async () => {
    server.use(
      http.get('*/api/v1/clusters/:id', () =>
        HttpResponse.json({
          id: 'c1',
          name: 'eu-west-kafka',
          system: { id: 'kafka', name: 'Apache Kafka' },
          connection: {
            seedUrls: [],
            declared: true,
            kafka: {
              bootstrapServers: ['kafka-1.example.com:9093', 'kafka-2.example.com:9093'],
              securityProtocol: 'SASL_SSL',
              saslMechanism: 'SCRAM-SHA-512',
              username: 'rahdar',
              secretStored: true,
              registryKind: 'none',
              registrySecretStored: false,
              connectSecretStored: false,
            },
          },
        }),
      ),
    );
    renderWithProviders(<ConnectionSection clusterId="c1" />);

    expect(await screen.findByText('kafka-2.example.com:9093')).toBeVisible();
    expect(screen.getByText("Declared in the server's clusters file. Change it there.")).toBeVisible();
    expect(screen.queryByText('Schema registry')).not.toBeInTheDocument();
    expect(screen.queryByRole('button')).not.toBeInTheDocument();
    expect(screen.queryByRole('textbox')).not.toBeInTheDocument();
  });
});
