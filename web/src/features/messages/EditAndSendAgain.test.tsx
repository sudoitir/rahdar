import { afterEach, describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { notifications } from '@mantine/notifications';

import type { MessageTarget } from '../../kernel/actions/types.ts';
import { ledger } from '../../test/features.ts';
import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { ARTEMIS_KINDS } from '../../test/wire.ts';

vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useParams: () => ({ clusterId: 'c1' }),
  useNavigate: () => () => {},
}));

const { SendAgain, ProduceAgain, targetOf } = await import('./EditAndSendAgain.tsx');

afterEach(() => act(() => notifications.clean()));

const message = (over: Record<string, unknown> = {}) => ({
  position: '146',
  type: 3,
  durable: true,
  priority: 4,
  expiration: 0,
  size: 8,
  correlationId: 'ord-7',
  body: '{"id":7}',
  bodyEncoding: 'TEXT',
  bodyTruncated: false,
  stringProperties: { region: 'eu', _AMQ_ORIG_QUEUE: 'orders' },
  intProperties: { attempt: 3 },
  longProperties: {},
  doubleProperties: {},
  booleanProperties: {},
  binaryProperties: [],
  redactions: [],
  withheld: [],
  tombstone: false,
  headers: [],
  ...over,
});

const row = (name: string, over: Record<string, unknown> = {}) => ({
  id: `artemis.queue/${name}`,
  kind: 'artemis.queue',
  name,
  destination: `artemis.address/${name}`,
  perNode: [],
  nativeAttributes: {},
  backlog: { value: 1, accuracy: 'EXACT', reason: null, breakdown: false },
  allowedActions: [],
  ...over,
});

/** A broker holding these subscriptions; answers what was sent, and where. */
function world(detail: () => Response, subscriptions = [row('DLQ', { deadLetter: true }), row('orders')]) {
  const sent: { path: string; body: Record<string, unknown> }[] = [];
  server.use(
    http.get('*/api/v1/clusters/c1', () =>
      HttpResponse.json({
        id: 'c1',
        name: 'prod',
        topology: { clusterId: 'c1', nodes: [] },
        kinds: [...ARTEMIS_KINDS, { id: 'kafka.topic', resourceClass: 'DESTINATION', verbs: [], partitioned: true }],
        features: ledger(),
        health: { clusterId: 'c1', level: 'OK', liveEndpointNames: [], notes: [] },
      }),
    ),
    http.get('*/api/v1/clusters/c1/subscriptions', () =>
      HttpResponse.json({ data: subscriptions, page: 1, pageSize: 50, count: subscriptions.length, hasNext: false }),
    ),
    http.get('*/api/v1/clusters/c1/destinations', () =>
      HttpResponse.json({ data: [], page: 1, pageSize: 50, count: 0, hasNext: false }),
    ),
    http.get('*/api/v1/clusters/c1/resources/*', () => detail()),
    http.post('*/api/v1/clusters/c1/resources/*', async ({ request }) => {
      sent.push({
        path: new URL(request.url).pathname.replace(/.*resources\//, ''),
        body: (await request.json()) as Record<string, unknown>,
      });
      return HttpResponse.json({ affectedCount: 1, node: 'n1' });
    }),
  );
  return sent;
}

const target: MessageTarget = {
  subscription: { id: 'artemis.queue/DLQ', kind: 'artemis.queue', name: 'DLQ' },
  position: '146',
};

const show = (onClose = vi.fn()) => {
  renderWithProviders(<SendAgain clusterId="c1" target={target} opened onClose={onClose} />);
  return onClose;
};

describe('Edit and send again', () => {
  it('sends the edited message to where the dead letter came from, its properties still typed', async () => {
    const sent = world(() => HttpResponse.json(message()));
    const onClose = show();
    const user = userEvent.setup();

    const body = await screen.findByLabelText('Content');
    await waitFor(() => expect(body).toHaveValue('{"id":7}'));
    expect(screen.getByLabelText('Send to')).toHaveValue('orders');
    expect(screen.getByText('Sends a new message. The original stays in DLQ.')).toBeInTheDocument();
    expect(screen.queryByText('Not everything could be copied')).not.toBeInTheDocument();

    await user.clear(body);
    await user.type(body, 'fixed');
    await user.click(screen.getByRole('button', { name: 'Send message' }));

    await waitFor(() => expect(sent).toHaveLength(1));
    expect(sent[0]!.path).toBe('artemis.queue/orders/messages');
    expect(sent[0]!.body).toMatchObject({
      body: 'fixed',
      headers: { correlationId: 'ord-7' },
      properties: { region: 'eu', attempt: 3 },
    });
    await waitFor(() => expect(onClose).toHaveBeenCalled());
  });

  it('asks where to send a dead letter that does not say where it came from', async () => {
    const sent = world(() => HttpResponse.json(message({ stringProperties: {} })));
    show();
    const user = userEvent.setup();

    await waitFor(() => expect(screen.getByLabelText('Content')).toHaveValue('{"id":7}'));
    await waitFor(() => expect(screen.getByLabelText('Send to')).toHaveValue(''));
    await user.click(screen.getByRole('button', { name: 'Send message' }));

    expect(await screen.findByText('Name the subscription to send to.')).toBeInTheDocument();
    expect(sent).toEqual([]);
  });

  it('says what it left out, and leaves the body empty rather than cut', async () => {
    world(() => HttpResponse.json(message({ body: '{"id', bodyTruncated: true })));
    show();

    expect(await screen.findByText(/Left out: body \(only its start could be read\)\./)).toBeInTheDocument();
    expect(screen.getByLabelText('Content')).toHaveValue('');
  });

  it('keeps the form open with what was typed when the broker did not confirm the send', async () => {
    world(() => HttpResponse.json(message()));
    server.use(
      http.post('*/api/v1/clusters/c1/resources/*', () =>
        HttpResponse.json({ inDoubt: true, detail: 'Not confirmed.' }, { status: 202 }),
      ),
    );
    const onClose = show();
    const user = userEvent.setup();
    const body = await screen.findByLabelText('Content');
    await waitFor(() => expect(body).toHaveValue('{"id":7}'));
    await user.type(body, '!');
    await waitFor(() => expect(screen.getByLabelText('Send to')).toHaveValue('orders'));
    await user.click(screen.getByRole('button', { name: 'Send message' }));

    await waitFor(() => expect(screen.getByRole('button', { name: 'Send message' })).toBeEnabled());
    expect(body).toHaveValue('{"id":7}!');
    expect(onClose).not.toHaveBeenCalled();
  });

  it('refuses text where the message had a number', async () => {
    const sent = world(() => HttpResponse.json(message()));
    show();
    const user = userEvent.setup();
    const attempt = await screen.findByLabelText('Value (number)');
    await user.clear(attempt);
    await user.type(attempt, '9007199254740993');
    await user.click(screen.getByRole('button', { name: 'Send message' }));
    expect(await screen.findByText('This number is too large to send exactly.')).toBeInTheDocument();
    expect(sent).toEqual([]);
  });

  it('says when the address feeds other subscriptions too', async () => {
    world(
      () => HttpResponse.json(message()),
      [row('DLQ', { deadLetter: true }), row('orders'), row('orders-audit', { destination: 'artemis.address/orders' })],
    );
    show();
    expect(await screen.findByText('orders also feeds another subscription.')).toBeInTheDocument();
  });

  it('says why when the message cannot be read, and offers no form', async () => {
    world(() =>
      HttpResponse.json(
        { type: 'https://rahdar.dev/problems/not-found', title: 'Resource not found', status: 404, detail: 'Gone.' },
        { status: 404 },
      ),
    );
    show();

    const dialog = await screen.findByRole('dialog');
    expect(await within(dialog).findByText(/Gone\./)).toBeInTheDocument();
    expect(within(dialog).queryByRole('button', { name: 'Send message' })).not.toBeInTheDocument();
  });

  it('opens a record in the produce form, for the topic it first failed on', async () => {
    world(() =>
      HttpResponse.json(
        message({
          stringProperties: {},
          intProperties: {},
          key: 'k-1',
          keyEncoding: 'TEXT',
          headers: [
            { name: 'trace', value: 't-1', encoding: 'TEXT', masked: false },
            { name: 'kafka_dlt-original-topic', value: 'orders', encoding: 'TEXT', masked: false },
          ],
        }),
      ),
    );
    renderWithProviders(
      <ProduceAgain
        clusterId="c1"
        target={{
          subscription: { id: 'kafka.group-topic/g/orders.dlq', kind: 'kafka.group-topic', name: 'g/orders.dlq' },
          position: '5',
          partition: 0,
        }}
        opened
        onClose={vi.fn()}
      />,
    );

    await waitFor(() => expect(screen.getByLabelText('Value content')).toHaveValue('{"id":7}'));
    expect(screen.getByLabelText('Key content')).toHaveValue('k-1');
    expect(screen.getByLabelText('Topic')).toHaveValue('orders');
    expect(screen.getByLabelText('Name')).toHaveValue('trace');
  });
});

describe('the subscription a name means', () => {
  const queue = (vhost: string) => row('orders', { id: `rabbitmq.quorum-queue/${vhost}/orders` }) as never;
  const source = { id: 'rabbitmq.quorum-queue/a/orders', kind: 'rabbitmq.quorum-queue', name: 'orders' };

  it('is the one picked, even where the source has the same name', () => {
    expect(targetOf('orders', source, queue('b'), [queue('a'), queue('b')])?.id).toBe('rabbitmq.quorum-queue/b/orders');
  });

  it("is the one in the source's virtual host when it is only named", () => {
    const failed = { ...source, id: 'rabbitmq.quorum-queue/b/failed', name: 'failed' };
    expect(targetOf('orders', failed, null, [queue('a'), queue('b')])?.id).toBe('rabbitmq.quorum-queue/b/orders');
    expect(targetOf('orders', failed, null, [queue('a')])).toBeUndefined();
  });
});
