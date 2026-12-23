import { describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { cursorPaged } from '../../kernel/api/paging.ts';
import { holdButton } from '../../test/hold.ts';
import { hiddenHosts } from '../../test/listGaps.ts';
import { mockRabbitMqCluster } from '../../test/rabbitmqCluster.ts';
import { ledger } from '../../test/features.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { RABBITMQ_KINDS, RABBITMQ_SYSTEM } from '../../test/wire.ts';

const SHOVEL = {
  id: 's1',
  vhost: 'orders',
  name: 'copy-orders',
  state: 'running',
  source: 'queue orders.in',
  destination: 'queue backup',
  managedBy: null,
};
const STATIC = { ...SHOVEL, id: 's2', name: 'from-config', managedBy: 'configuration' };
const LINK = {
  vhost: 'orders',
  upstream: 'eu',
  type: 'exchange',
  name: 'events',
  status: 'running',
  source: 'amqp://eu',
};

const BASE = '*/api/v1/clusters/r1/rabbitmq';

function serve(shovels: object, links: object, handlers: Parameters<typeof server.use> = []) {
  mockRabbitMqCluster();
  server.use(
    http.get(`${BASE}/shovels`, () => HttpResponse.json(shovels)),
    http.get(`${BASE}/federation-links`, () => HttpResponse.json(links)),
    ...handlers,
  );
}

/** The cluster's ledger with these features, over the RabbitMQ defaults. */
function withFeatures(states: Parameters<typeof ledger>[0]) {
  server.use(
    http.get('*/api/v1/clusters/r1', () =>
      HttpResponse.json({
        id: 'r1',
        name: 'orders-mq',
        description: null,
        system: RABBITMQ_SYSTEM,
        kinds: RABBITMQ_KINDS,
        topology: { clusterId: 'r1', nodes: [] },
        features: ledger(states, {}, 'rabbitmq'),
        health: {
          clusterId: 'r1',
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

const page = (items: object[]) => ({ available: true, ...cursorPaged(items) });

describe('the shovels and federation links', () => {
  it('lists both, and refuses to delete a shovel the configuration defines, with the reason', async () => {
    serve(page([SHOVEL, STATIC]), page([LINK]));
    renderAppAt('/clusters/r1/rabbitmq/links');
    const shovels = await screen.findByRole('table', { name: 'Shovels' });
    expect(await within(shovels).findByText('copy-orders')).toBeInTheDocument();
    expect(within(shovels).getByRole('button', { name: 'Delete shovel copy-orders' })).toBeInTheDocument();
    expect(within(shovels).queryByRole('button', { name: 'Delete shovel from-config' })).not.toBeInTheDocument();
    expect(within(shovels).getByText(/defined in the node configuration/)).toBeInTheDocument();
    const links = await screen.findByRole('table', { name: 'Federation links' });
    expect(await within(links).findByText('eu')).toBeInTheDocument();
  });

  it('says what to enable when neither plugin is on, instead of an empty list', async () => {
    serve(page([]), page([]));
    withFeatures({
      'rabbitmq.links': { state: 'UNAVAILABLE', label: 'Shovels and federation', reason: 'Neither plugin is enabled.' },
      'rabbitmq.shovels': { state: 'UNAVAILABLE', reason: 'The shovel plugin is off.' },
      'rabbitmq.federation': { state: 'UNAVAILABLE', reason: 'The federation plugin is off.' },
    });
    renderAppAt('/clusters/r1/rabbitmq/links');

    expect(await screen.findByText('Not on this cluster')).toBeInTheDocument();
    expect(screen.getByText('Neither plugin is enabled.')).toBeInTheDocument();
  });

  it('lists only the block whose plugin is on', async () => {
    serve(page([SHOVEL]), page([]));
    withFeatures({
      'rabbitmq.federation': {
        state: 'UNAVAILABLE',
        label: 'Federation links',
        reason: 'The federation plugin is off.',
      },
    });
    renderAppAt('/clusters/r1/rabbitmq/links');

    expect(await screen.findByRole('table', { name: 'Shovels' })).toBeInTheDocument();
    expect(screen.queryByRole('table', { name: 'Federation links' })).not.toBeInTheDocument();
    expect(screen.queryByText('No federation links')).not.toBeInTheDocument();
  });

  it('says there is none when the plugins are on and nothing is defined', async () => {
    serve(page([]), page([]));
    renderAppAt('/clusters/r1/rabbitmq/links');
    expect(await screen.findByText('No shovels')).toBeInTheDocument();
    expect(await screen.findByText('No federation links')).toBeInTheDocument();
  });

  it('shows the error of a failed read', async () => {
    mockRabbitMqCluster();
    server.use(
      http.get(`${BASE}/shovels`, () =>
        HttpResponse.json({ title: 'Bad gateway', detail: 'No answer.' }, { status: 502 }),
      ),
      http.get(`${BASE}/federation-links`, () => HttpResponse.json(page([]))),
    );
    renderAppAt('/clusters/r1/rabbitmq/links');
    expect(await screen.findByText(/No answer/)).toBeInTheDocument();
  });

  it('previews a shovel delete and deletes it after a hold', async () => {
    const calls: string[] = [];
    serve(page([SHOVEL]), page([]), [
      http.delete(`${BASE}/shovels/s1\\:preview`, () => {
        calls.push('preview');
        return HttpResponse.json({
          effect: { count: 1, unit: 'changes', detail: 'Stops and removes the shovel.', changes: [], lines: [] },
          etag: 's-etag',
          identityBasis: 'CONFIGURATION',
        });
      }),
      http.delete(`${BASE}/shovels/s1`, ({ request }) => {
        calls.push(`delete ${new URL(request.url).searchParams.get('etag')}`);
        return HttpResponse.json({ id: 's1', identityBasis: 'CONFIGURATION', changes: [] });
      }),
    ]);
    const user = userEvent.setup();
    renderAppAt('/clusters/r1/rabbitmq/links');
    await user.click(await screen.findByRole('button', { name: 'Delete shovel copy-orders' }));
    const dialog = await screen.findByRole('dialog', { name: 'Delete a shovel' });
    expect(await within(dialog).findByText('Stops and removes the shovel.')).toBeInTheDocument();
    await holdButton(within(dialog).getByRole('button', { name: 'Delete 1 shovel' }));
    await waitFor(() => expect(calls).toEqual(['preview', 'delete s-etag']));
  });

  it("shows the driver's refusal of a delete where the control sits", async () => {
    serve(page([SHOVEL]), page([]), [
      http.delete(`${BASE}/shovels/s1\\:preview`, () =>
        HttpResponse.json({ title: 'Conflict', detail: 'A static shovel cannot be deleted.' }, { status: 409 }),
      ),
    ]);
    const user = userEvent.setup();
    renderAppAt('/clusters/r1/rabbitmq/links');
    await user.click(await screen.findByRole('button', { name: 'Delete shovel copy-orders' }));
    expect(await screen.findByText(/A static shovel cannot be deleted/)).toBeInTheDocument();
  });

  it('says once which virtual hosts are hidden, and claims of neither list that it is empty', async () => {
    const gap = hiddenHosts('billing', 'orders');
    const short = { ...page([]), gaps: [gap] };
    serve(short, short);
    renderAppAt('/clusters/r1/rabbitmq/links');
    expect(await screen.findByText('No shovels where Rahdar could look')).toBeInTheDocument();
    expect(await screen.findByText('No federation links where Rahdar could look')).toBeInTheDocument();
    expect(screen.getAllByText(gap.reason)).toHaveLength(1);
  });

  it('says what one list leaves out when the other is whole', async () => {
    const gap = hiddenHosts('orders');
    serve(page([SHOVEL]), { ...page([]), gaps: [gap] });
    renderAppAt('/clusters/r1/rabbitmq/links');
    expect(await screen.findByText(gap.reason)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'What to grant' })).toHaveAttribute('aria-expanded', 'false');
  });
});
