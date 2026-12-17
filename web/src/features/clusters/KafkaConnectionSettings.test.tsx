import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { Notifications, notifications } from '@mantine/notifications';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { holding } from '../../test/access.ts';
import { holdButton } from '../../test/hold.ts';
import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { KAFKA_SYSTEM } from '../../test/wire.ts';
import { ConnectionSection } from './ClusterSettings.tsx';

const CLUSTER = '22222222-2222-2222-2222-222222222222';

const CHECK = {
  system: 'kafka',
  version: { text: '3.7.0', mode: 'KRaft', exact: true },
  supported: true,
  clusterId: 'abc',
  alreadyRegistered: { id: CLUSTER, name: 'events' },
  nodes: [{ id: '1', address: 'k1:9092', functions: ['BROKER'], outcome: 'OK', cause: null, message: null }],
  quorum: { available: true, leader: '1', voters: 1 },
  access: [],
  failure: null,
};

function kafkaCluster() {
  server.use(
    http.get('*/api/v1/clusters/:id', () =>
      HttpResponse.json({
        id: CLUSTER,
        name: 'events',
        description: null,
        system: KAFKA_SYSTEM,
        connection: {
          seedUrls: [],
          kafka: {
            bootstrapServers: ['k1:9092'],
            securityProtocol: 'SASL_SSL',
            saslMechanism: 'SCRAM-SHA-512',
            username: 'rahdar',
            secretStored: true,
            tlsBundle: null,
            clientId: null,
          },
        },
      }),
    ),
  );
  const sent: { dryRun: boolean; body: { connection: Record<string, unknown> } }[] = [];
  server.use(
    http.patch('*/api/v1/clusters/:id', async ({ request }) => {
      const dryRun = new URL(request.url).searchParams.get('dryRun') === 'true';
      sent.push({ dryRun, body: (await request.json()) as never });
      return dryRun ? HttpResponse.json(CHECK) : HttpResponse.json({ id: CLUSTER, name: 'events', connection: {} });
    }),
  );
  return sent;
}

function open() {
  const user = userEvent.setup();
  renderWithProviders(
    <>
      <Notifications />
      <ConnectionSection clusterId={CLUSTER} />
    </>,
  );
  return user;
}

beforeEach(() => server.use(holding('*')));

afterEach(() => act(() => notifications.clean()));

describe('ConnectionSection of a Kafka cluster', () => {
  it('shows the stored connection with the Kafka fields and never a secret', async () => {
    kafkaCluster();
    open();

    expect(await screen.findByRole('textbox', { name: /Bootstrap servers/ })).toHaveValue('k1:9092');
    expect(screen.getByRole('combobox', { name: 'Security protocol' })).toHaveValue('SASL over TLS');
    expect(screen.getByLabelText('Username')).toHaveValue('rahdar');
    expect(screen.getByLabelText('Password')).toHaveValue('');
    expect(screen.queryByLabelText(/Broker management URL/)).not.toBeInTheDocument();
  });

  it('asks for the password again when a new server is added, and says why', async () => {
    kafkaCluster();
    const user = open();
    const servers = await screen.findByRole('textbox', { name: /Bootstrap servers/ });

    await user.type(servers, ' k2');
    await user.click(screen.getByRole('button', { name: 'Check connection' }));

    expect(await screen.findByText('Enter the password again: the connection changed.')).toBeInTheDocument();
  });

  it('checks a rotated password, then saves it with the secret and no stored one in the request', async () => {
    const sent = kafkaCluster();
    const user = open();
    await user.type(await screen.findByLabelText('Password'), 'new-secret');
    expect(screen.getByRole('button', { name: 'Save connection' })).toBeDisabled();
    expect(screen.getByText('Check the connection before saving.')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Check connection' }));
    // The cluster being edited is not "already registered" to itself.
    await screen.findByText('Apache Kafka 3.7.0');
    await user.click(screen.getByRole('button', { name: 'Save connection' }));
    const dialog = await screen.findByRole('dialog', { name: 'Save the connection' });
    await holdButton(within(dialog).getByRole('button', { name: 'Save connection' }));

    await waitFor(() => expect(sent.map((s) => s.dryRun)).toEqual([true, false]));
    expect(sent[1].body.connection).toMatchObject({
      system: 'kafka',
      bootstrapServers: ['k1:9092'],
      credentials: { username: 'rahdar', password: 'new-secret' },
    });
  });
});

describe('the connection section of a Kafka cluster', () => {
  it('asks for the registry kind when a URL is stored without one, and clears that once the kind matches', async () => {
    server.use(
      http.get('*/api/v1/clusters/:id', () =>
        HttpResponse.json({
          id: CLUSTER,
          name: 'events',
          description: null,
          system: KAFKA_SYSTEM,
          connection: {
            seedUrls: [],
            kafka: {
              bootstrapServers: ['k1:9092'],
              securityProtocol: 'PLAINTEXT',
              secretStored: false,
              registryKind: 'none',
              registryUrl: 'https://registry:8081',
              registrySecretStored: false,
            },
          },
        }),
      ),
    );
    const user = open();
    await user.click(await screen.findByRole('button', { name: 'Check connection' }));
    expect(
      await screen.findByText('Set the registry kind to Confluent-compatible, or clear the URL.'),
    ).toBeInTheDocument();

    await user.click(screen.getByRole('combobox', { name: 'Schema registry' }));
    await user.click(await screen.findByRole('option', { name: 'Confluent-compatible' }));
    expect(screen.getByRole('textbox', { name: 'Registry URL' })).toHaveValue('https://registry:8081');
    expect(
      screen.queryByText('Set the registry kind to Confluent-compatible, or clear the URL.'),
    ).not.toBeInTheDocument();
  });

  it('asks for the registry credential again when the registry changes, and clears that once it is entered', async () => {
    server.use(
      http.get('*/api/v1/clusters/:id', () =>
        HttpResponse.json({
          id: CLUSTER,
          name: 'events',
          description: null,
          system: KAFKA_SYSTEM,
          connection: {
            seedUrls: [],
            kafka: {
              bootstrapServers: ['k1:9092'],
              securityProtocol: 'PLAINTEXT',
              secretStored: false,
              registryKind: 'confluent',
              registryUrl: 'https://registry:8081',
              registrySecretStored: true,
            },
          },
        }),
      ),
    );
    const user = open();
    const url = await screen.findByRole('textbox', { name: 'Registry URL' });
    expect(url).toHaveValue('https://registry:8081');
    await user.clear(url);
    await user.type(url, 'https://other:8081');
    await user.click(screen.getByRole('button', { name: 'Check connection' }));
    expect(
      await screen.findByText(
        'Enter the registry credential again: the stored one is never sent to a registry the cluster did not already use.',
      ),
    ).toBeInTheDocument();

    await user.type(screen.getByLabelText('Registry credential'), 'user:secret');
    await user.tab();
    expect(screen.queryByText(/the stored one is never sent to a registry/)).not.toBeInTheDocument();
  });

  it('shows the Connect endpoint and that a credential is stored, and clears it when removed', async () => {
    server.use(
      http.get('*/api/v1/clusters/:id', () =>
        HttpResponse.json({
          id: CLUSTER,
          name: 'events',
          description: null,
          system: KAFKA_SYSTEM,
          connection: {
            seedUrls: [],
            kafka: {
              bootstrapServers: ['k1:9092'],
              securityProtocol: 'PLAINTEXT',
              secretStored: false,
              connectUrl: 'https://connect:8083',
              connectSecretStored: true,
            },
          },
        }),
      ),
    );
    const sent: { body: { connection: Record<string, unknown> } }[] = [];
    server.use(
      http.patch('*/api/v1/clusters/:id', async ({ request }) => {
        sent.push({ body: (await request.json()) as never });
        return HttpResponse.json(CHECK);
      }),
    );
    const user = open();
    expect(await screen.findByRole('textbox', { name: 'Kafka Connect URL' })).toHaveValue('https://connect:8083');
    expect(screen.getByLabelText('Connect credential')).toHaveValue('');
    expect(screen.getByText(/A credential is stored\. Leave empty to keep it/)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Remove the Connect endpoint' }));
    expect(screen.queryByLabelText('Connect credential')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Check connection' }));
    await waitFor(() => expect(sent).toHaveLength(1));
    expect(sent[0].body.connection).toMatchObject({ connectUrl: '' });
    expect(sent[0].body.connection).not.toHaveProperty('connectCredentials');
  });

  it('asks for the Connect credential again when the endpoint changes, and refuses a URL that is not http', async () => {
    server.use(
      http.get('*/api/v1/clusters/:id', () =>
        HttpResponse.json({
          id: CLUSTER,
          name: 'events',
          description: null,
          system: KAFKA_SYSTEM,
          connection: {
            seedUrls: [],
            kafka: {
              bootstrapServers: ['k1:9092'],
              securityProtocol: 'PLAINTEXT',
              secretStored: false,
              connectUrl: 'https://connect:8083',
              connectSecretStored: true,
            },
          },
        }),
      ),
    );
    const user = open();
    const url = await screen.findByRole('textbox', { name: 'Kafka Connect URL' });
    await user.clear(url);
    await user.type(url, 'ftp://other');
    await user.click(screen.getByRole('button', { name: 'Check connection' }));
    expect(await screen.findByText('The Connect URL must be an http or https URL.')).toBeInTheDocument();

    await user.clear(url);
    await user.type(url, 'https://other:8083');
    await user.click(screen.getByRole('button', { name: 'Check connection' }));
    expect(await screen.findByText(/Enter the Connect credential again/)).toBeInTheDocument();
  });

  it('leaves the Connect endpoint and the rest of the form read-only, with the reason, for someone who cannot change the connection', async () => {
    kafkaCluster();
    server.use(holding('cluster:read'));
    open();
    const url = await screen.findByRole('textbox', { name: 'Kafka Connect URL' });
    await waitFor(() => expect(url).toBeDisabled());
    expect(screen.getByRole('textbox', { name: /Bootstrap servers/ })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Check connection' })).toBeDisabled();
    expect(screen.getByText(/Change the connection/)).toBeInTheDocument();
  });
});
