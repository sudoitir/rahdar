import { describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';

import { server } from '../../test/setup.ts';
import { renderWithProviders } from '../../test/render.tsx';
import { mockRabbitMqCluster } from '../../test/rabbitmqCluster.ts';

const { TestRoutingDialog } = await import('./TestRouting.tsx');
const { PublishDialog } = await import('./PublishToExchange.tsx');

const PREVIEW = '*/api/v1/clusters/r1/rabbitmq/routing\\:preview';

function answers(
  answer: (asked: { routingKey: string; headers: Record<string, string> }) => object,
  permissions?: string[],
) {
  const asked: unknown[] = [];
  mockRabbitMqCluster(permissions);
  server.use(
    http.post(PREVIEW, async ({ request }) => {
      const body = (await request.json()) as never;
      asked.push(body);
      return HttpResponse.json(answer(body));
    }),
  );
  return asked;
}

const show = () =>
  renderWithProviders(
    <TestRoutingDialog clusterId="r1" vhost="orders" exchange="events" opened onClose={() => undefined} />,
  );

describe('testing a routing key', () => {
  it('names the queues and the way to each as the key is typed', async () => {
    const asked = answers(({ routingKey }) => ({
      queues:
        routingKey === 'order.created'
          ? [
              {
                id: 'rabbitmq.quorum-queue/orders/audit',
                name: 'audit',
                path: [
                  { exchange: 'events', bindingKey: 'order.#', alternate: false },
                  { exchange: 'archive', bindingKey: '', alternate: false },
                ],
              },
            ]
          : [],
      unknown: [],
    }));
    const user = userEvent.setup();
    show();
    expect(await screen.findByText('No queue would get it')).toBeInTheDocument();
    await user.type(screen.getByRole('textbox', { name: 'Routing key' }), 'order.created');

    const queues = await screen.findByRole('list', { name: 'Queues that would get it' });
    expect(within(queues).getByRole('listitem')).toHaveTextContent('auditeventsorder.#→archive');
    // The answer follows the settled key, not each letter of it.
    expect(asked.length).toBeLessThan(5);
    expect(asked.at(-1)).toEqual({ vhost: 'orders', exchange: 'events', routingKey: 'order.created', headers: {} });
  });

  it('never says that no queue would get it when the exchange chooses by itself', async () => {
    answers(() => ({
      queues: [],
      unknown: [{ code: 'EXCHANGE_TYPE', exchange: 'events', detail: 'Exchange events is of type x-random.' }],
    }));
    show();
    expect(await screen.findByText('Cannot tell which queues')).toBeInTheDocument();
    expect(screen.getByText('Exchange events is of type x-random.')).toBeInTheDocument();
    expect(screen.queryByText('No queue would get it')).not.toBeInTheDocument();
  });

  it('says that the broker refuses a message for an internal exchange', async () => {
    answers(() => ({ queues: [], refused: 'Exchange events is internal.', unknown: [] }));
    show();
    expect(await screen.findByText('RabbitMQ would refuse it')).toBeInTheDocument();
    expect(screen.getByText('Exchange events is internal.')).toBeInTheDocument();
    expect(screen.queryByText('No queue would get it')).not.toBeInTheDocument();
  });

  it('marks the last answer as outdated from the first letter of another key', async () => {
    answers(() => ({ queues: [{ id: 'rabbitmq.stream/orders/eu', name: 'eu', path: [] }], unknown: [] }));
    const user = userEvent.setup();
    show();
    expect(await screen.findByText('Goes to')).toBeInTheDocument();
    await user.type(screen.getByRole('textbox', { name: 'Routing key' }), 'a');
    expect(screen.getByText('Checking…')).toBeInTheDocument();
    expect(await screen.findByText('Goes to')).toBeInTheDocument();
  });

  it('tells someone who may not read the bindings so', async () => {
    answers(() => ({ queues: [], unknown: [] }), ['cluster:read', 'message:send']);
    show();
    expect(await screen.findByText(/You may not read this cluster's bindings/)).toBeInTheDocument();
    expect(screen.queryByText('No queue would get it')).not.toBeInTheDocument();
  });

  it('says why when the broker could not be asked', async () => {
    mockRabbitMqCluster();
    server.use(
      http.post(PREVIEW, () =>
        HttpResponse.json(
          { type: 'https://x/problems/not-found', title: 'Not found', status: 404, detail: 'No exchange events.' },
          { status: 404 },
        ),
      ),
    );
    show();
    expect(await screen.findByText(/Could not tell which queues get it: .*No exchange events/)).toBeInTheDocument();
  });

  it('asks for an exchange of the default virtual host by its real name', async () => {
    const asked = answers(() => ({ queues: [], unknown: [] }));
    const exchange = { id: 'rabbitmq.exchange/%2F/events', kind: 'rabbitmq.exchange', name: 'events' };
    renderWithProviders(<PublishDialog clusterId="r1" exchange={exchange} opened onClose={() => undefined} />);
    await waitFor(() => expect(asked.at(-1)).toMatchObject({ vhost: '/', exchange: 'events' }));
  });

  it('shows the same answer while a message is written, headers included', async () => {
    const asked = answers(({ headers }) => ({
      queues: headers.tenant ? [{ id: 'rabbitmq.stream/orders/eu', name: 'eu', path: [] }] : [],
      unknown: [],
    }));
    const user = userEvent.setup();
    const exchange = { id: 'rabbitmq.exchange/orders/events', kind: 'rabbitmq.exchange', name: 'events' };
    renderWithProviders(<PublishDialog clusterId="r1" exchange={exchange} opened onClose={() => undefined} />);
    await user.click(await screen.findByRole('button', { name: 'Add header' }));
    await user.type(screen.getByRole('textbox', { name: 'Name' }), 'tenant');
    await user.type(screen.getByRole('textbox', { name: 'Value' }), 'eu');

    await waitFor(() => expect(asked.at(-1)).toMatchObject({ vhost: 'orders', headers: { tenant: 'eu' } }));
    expect(await screen.findByRole('list', { name: 'Queues that would get it' })).toHaveTextContent('eu');
  });
});
