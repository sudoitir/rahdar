import { afterEach, describe, expect, it, beforeEach } from 'vitest';
import { http, HttpResponse } from 'msw';
import { Notifications, notifications } from '@mantine/notifications';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { holding } from '../../test/access.ts';
import { holdButton } from '../../test/hold.ts';
import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { ConnectionSection } from './ClusterSettings.tsx';

const CLUSTER = '44444444-4444-4444-4444-444444444444';

const node = (id: string, serving: 'ACTIVE' | 'STANDBY') => ({
  id,
  address: `http://${id}:8161/api/jolokia`,
  functions: ['BROKER'],
  outcome: 'OK',
  cause: null,
  message: null,
  serving,
});

const CHECK = {
  system: 'activemq',
  version: { text: '5.18.3', exact: true },
  supported: true,
  clusterId: null,
  alreadyRegistered: { id: CLUSTER, name: 'orders' },
  nodes: [node('a', 'ACTIVE'), node('b', 'STANDBY')],
  access: [],
  failure: null,
  contributions: {},
  features: [],
};

function classicCluster(check: object = CHECK, storeGroup: string | null = null) {
  server.use(
    http.get('*/api/v1/clusters/:id', () =>
      HttpResponse.json({
        id: CLUSTER,
        name: 'orders',
        description: null,
        system: { id: 'activemq', name: 'Apache ActiveMQ Classic' },
        connection: {
          seedUrls: [],
          activemq: {
            nodes: [
              { name: 'a', openwireUrl: 'tcp://a:61616', jolokiaUrl: 'http://a:8161/api/jolokia', storeGroup },
              { name: 'b', openwireUrl: 'tcp://b:61616', jolokiaUrl: 'http://b:8161/api/jolokia', storeGroup },
            ],
            username: 'admin',
            secretStored: true,
            tlsBundle: null,
            watchIntervalSeconds: 10,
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
      if (!dryRun) return HttpResponse.json({ id: CLUSTER, name: 'orders', connection: {} });
      return check instanceof Response ? check : HttpResponse.json(check);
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

describe('ConnectionSection of an ActiveMQ Classic cluster', () => {
  it('shows the stored nodes and account with the Classic fields, and never the password', async () => {
    classicCluster();
    open();

    expect(await screen.findByRole('textbox', { name: 'Node 1 OpenWire URL' })).toHaveValue('tcp://a:61616');
    expect(screen.getByRole('textbox', { name: 'Node 2 Jolokia URL' })).toHaveValue('http://b:8161/api/jolokia');
    expect(screen.getByLabelText('User name')).toHaveValue('admin');
    expect(screen.getByLabelText('Password')).toHaveValue('');
    expect(screen.getByLabelText('Password')).toHaveAccessibleDescription('Leave empty to keep the stored one.');
    expect(screen.getByText(/A changed address or user needs the password again/)).toBeInTheDocument();
    expect(screen.queryByLabelText(/Broker management URL/)).not.toBeInTheDocument();
  });

  it('reads a stored shared-store pair back as each node sharing with the other', async () => {
    classicCluster(CHECK, 'a');
    open();

    expect(await screen.findByRole('combobox', { name: 'Node 1 message store' })).toHaveValue('Shared with b');
    expect(screen.getByRole('combobox', { name: 'Node 2 message store' })).toHaveValue('Shared with a');
    expect(screen.getByText('Shared-store pair')).toBeInTheDocument();
  });

  it('turns a pair into a network once both ends are given their own store', async () => {
    classicCluster(CHECK, 'a');
    const user = open();
    await user.click(await screen.findByRole('combobox', { name: 'Node 2 message store' }));
    await user.click(await screen.findByRole('option', { name: 'Its own store' }));

    // Node 1 still names node 2, and a link from either end joins them: unlink both for a network.
    expect(await screen.findByText('Shared-store pair')).toBeInTheDocument();
    await user.click(screen.getByRole('combobox', { name: 'Node 1 message store' }));
    await user.click(await screen.findByRole('option', { name: 'Its own store' }));
    expect(await screen.findByText('Network of 2 brokers')).toBeInTheDocument();
  });

  it('says a link is stale when the node it names is renamed, and clears it when it is chosen again', async () => {
    classicCluster(CHECK, 'a');
    const user = open();
    const name = await screen.findByRole('textbox', { name: 'Node 1 name' });
    await user.clear(name);
    await user.type(name, 'x');

    expect(
      await screen.findByText('a is no longer in this list. Choose another node, or Its own store.'),
    ).toBeInTheDocument();
    await user.click(screen.getByRole('combobox', { name: 'Node 2 message store' }));
    await user.click(await screen.findByRole('option', { name: 'Shared with x' }));
    await waitFor(() =>
      expect(
        screen.queryByText('a is no longer in this list. Choose another node, or Its own store.'),
      ).not.toBeInTheDocument(),
    );
  });

  it('asks for the password again when a node address changes, and says why', async () => {
    classicCluster();
    const user = open();
    const jolokia = await screen.findByRole('textbox', { name: 'Node 2 Jolokia URL' });

    await user.type(jolokia, '2');
    await user.click(screen.getByRole('button', { name: 'Check connection' }));

    expect(await screen.findByText('Enter the password again: the connection changed.')).toBeInTheDocument();
  });

  it('saves a renamed cluster with an empty password, which the server keeps, and without a confirmation', async () => {
    const sent = classicCluster();
    const user = open();
    const name = await screen.findByLabelText('Name');
    await user.clear(name);
    await user.type(name, 'orders-2');
    await user.click(screen.getByRole('button', { name: 'Check connection' }));
    await screen.findByText('Apache ActiveMQ Classic 5.18.3');
    await user.click(screen.getByRole('button', { name: 'Save connection' }));

    await waitFor(() => expect(sent.map((s) => s.dryRun)).toEqual([true, false]));
    expect(sent[1].body.connection).toEqual({
      system: 'activemq',
      nodes: [
        { name: 'a', openwireUrl: 'tcp://a:61616', jolokiaUrl: 'http://a:8161/api/jolokia' },
        { name: 'b', openwireUrl: 'tcp://b:61616', jolokiaUrl: 'http://b:8161/api/jolokia' },
      ],
      credentials: { username: 'admin', password: '' },
      tlsBundle: '',
      watchIntervalSeconds: 10,
    });
  });

  it('checks a rotated password, then saves it after a held confirmation', async () => {
    const sent = classicCluster();
    const user = open();
    await user.type(await screen.findByLabelText('Password'), 'new-secret');
    expect(screen.getByRole('button', { name: 'Save connection' })).toBeDisabled();
    expect(screen.getByText('Check the connection before saving.')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Check connection' }));
    await screen.findByText('Apache ActiveMQ Classic 5.18.3');
    await user.click(screen.getByRole('button', { name: 'Save connection' }));
    const dialog = await screen.findByRole('dialog', { name: 'Save the connection' });
    await holdButton(within(dialog).getByRole('button', { name: 'Save connection' }));

    await waitFor(() => expect(sent.map((s) => s.dryRun)).toEqual([true, false]));
    expect(sent[1].body.connection).toMatchObject({ credentials: { username: 'admin', password: 'new-secret' } });
  });

  it('will not save while two nodes both serve, and says why', async () => {
    classicCluster({ ...CHECK, nodes: [node('a', 'ACTIVE'), node('b', 'ACTIVE')] });
    const user = open();
    const name = await screen.findByLabelText('Name');
    await user.type(name, '2');
    await user.click(screen.getByRole('button', { name: 'Check connection' }));

    expect(await screen.findByText('Two nodes both serve this store')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Save connection' })).toBeDisabled();
    expect(
      screen.getByText('Two nodes both serve this store. Stop one of them, then check again.'),
    ).toBeInTheDocument();
  });

  it('shows a refused address on the field the server named', async () => {
    classicCluster(
      HttpResponse.json(
        {
          type: 'https://rahdar.dev/problems/endpoint-refused',
          title: 'This address is not allowed',
          detail: 'The host resolves to a link-local address.',
          status: 422,
          field: 'nodes[0].jolokiaUrl',
          rule: 'link-local',
        },
        { status: 422, headers: { 'Content-Type': 'application/problem+json' } },
      ),
    );
    const user = open();
    await user.type(await screen.findByLabelText('Name'), '2');
    await user.click(screen.getByRole('button', { name: 'Check connection' }));

    await waitFor(() => expect(screen.getByRole('textbox', { name: 'Node 1 Jolokia URL' })).toBeInvalid());
    expect(screen.getByRole('textbox', { name: 'Node 1 Jolokia URL' })).toHaveAccessibleDescription(
      /The host resolves to a link-local address\./,
    );
  });
});
