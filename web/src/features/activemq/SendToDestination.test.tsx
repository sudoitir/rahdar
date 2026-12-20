import { describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { Menu } from '@mantine/core';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import type { ActionHost, DestinationTarget } from '../../kernel/actions/types.ts';
import { featureStatus } from '../../kernel/shell/useClusterFeature.ts';
import { ledger } from '../../test/features.ts';
import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';

vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useParams: () => ({ clusterId: 'c1' }),
  useNavigate: () => () => {},
}));

const { SendToDestination } = await import('./SendToDestination.tsx');
const { activemqFeature } = await import('./feature.ts');
const { SendMessage } = await import('../messages/index.ts');

const topic: DestinationTarget = { id: 'activemq.topic/prices', kind: 'activemq.topic', name: 'prices' };

function serve(verbs: string[], permissions: string[]) {
  server.use(
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'op',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions }],
      }),
    ),
    http.get('*/api/v1/clusters/c1', () =>
      HttpResponse.json({
        id: 'c1',
        name: 'classic',
        topology: { clusterId: 'c1', nodes: [] },
        system: { id: 'activemq', name: 'Apache ActiveMQ Classic' },
        kinds: [
          {
            id: 'activemq.queue',
            resourceClass: 'SUBSCRIPTION',
            partitioned: false,
            label: { singular: 'Queue', plural: 'Queues' },
            verbs: ['create', 'delete'],
          },
          {
            id: 'activemq.topic',
            resourceClass: 'DESTINATION',
            partitioned: false,
            label: { singular: 'Topic', plural: 'Topics' },
            verbs,
          },
        ],
        features: ledger({}, {}, 'activemq'),
      }),
    ),
  );
}

function row(host: ActionHost) {
  return renderWithProviders(
    <Menu opened withinPortal={false}>
      <Menu.Target>
        <button>Row actions</button>
      </Menu.Target>
      <Menu.Dropdown>
        <SendToDestination clusterId="c1" target={topic} host={host} mode="act" />
      </Menu.Dropdown>
    </Menu>,
  );
}

const hostOf = () => ({ open: vi.fn(), explain: vi.fn() }) as unknown as ActionHost;

describe('Send message… on a destination row', () => {
  it('opens the send dialog for the destination when the kind takes messages and the caller may send', async () => {
    serve(['create', 'send'], ['*']);
    const host = hostOf();
    const user = userEvent.setup();
    row(host);

    await user.click(await screen.findByRole('menuitem', { name: 'Send message…' }));

    expect(host.open).toHaveBeenCalledWith(
      expect.anything(),
      expect.objectContaining({ clusterId: 'c1', target: topic }),
    );
  });

  it('stays visible and disabled, and explains itself, without message:send', async () => {
    serve(['create', 'send'], ['destination:read']);
    const host = hostOf();
    const user = userEvent.setup();
    row(host);

    const item = await screen.findByRole('menuitem', { name: 'Send message…' });
    await waitFor(() => expect(item).toHaveAttribute('aria-disabled', 'true'));
    await user.click(item);
    expect(host.explain).toHaveBeenCalledWith(
      expect.objectContaining({ kind: 'blocked' }),
      'sending a message to this destination',
    );
    expect(host.open).not.toHaveBeenCalled();
  });

  it('is not offered on a cluster whose kind has no send verb, whatever the system', async () => {
    serve(['create', 'delete'], ['*']);
    row(hostOf());

    await screen.findByRole('button', { name: 'Row actions' });
    await waitFor(() => expect(screen.queryByRole('menuitem', { name: 'Send message…' })).not.toBeInTheDocument());
  });

  it('is not offered for a kind that cannot be sent to', async () => {
    serve(['create'], ['*']);
    row(hostOf());

    await screen.findByRole('button', { name: 'Row actions' });
    await waitFor(() => expect(screen.queryByRole('menuitem', { name: 'Send message…' })).not.toBeInTheDocument());
  });
});

describe('who contributes the item', () => {
  const entries = activemqFeature.slots?.['destination.actions'] ?? [];

  it('is the ActiveMQ feature, for ActiveMQ clusters only', () => {
    expect(entries.map((e) => e.id)).toEqual(['activemq.send']);
    expect(entries.every((e) => e.feature === 'system.activemq')).toBe(true);
  });

  it('is left out of a RabbitMQ cluster, whose exchange has its own Publish', () => {
    const rabbit = ledger({}, {}, 'rabbitmq');
    expect(entries.some((e) => featureStatus(rabbit, e.feature).visible)).toBe(false);
    expect(entries.every((e) => featureStatus(ledger({}, {}, 'activemq'), e.feature).visible)).toBe(true);
  });

  it('gives a Classic queue row nothing, since a queue has no send verb of its own', async () => {
    serve(['create', 'delete'], ['*']);
    renderWithProviders(
      <Menu opened withinPortal={false}>
        <Menu.Target>
          <button>Row actions</button>
        </Menu.Target>
        <Menu.Dropdown>
          <SendToDestination
            clusterId="c1"
            target={{ id: 'activemq.queue/orders', kind: 'activemq.queue', name: 'orders' }}
            host={{ open: vi.fn(), explain: vi.fn(), copy: vi.fn() }}
            mode="act"
          />
        </Menu.Dropdown>
      </Menu>,
    );
    await screen.findByRole('button', { name: 'Row actions' });
    await waitFor(() => expect(screen.queryByRole('menuitem', { name: 'Send message…' })).not.toBeInTheDocument());
  });
});

describe('sending to a destination', () => {
  it('posts to the destination itself, not to a subscription built from its name', async () => {
    serve(['send'], ['*']);
    const urls: string[] = [];
    server.use(
      http.post('*/api/v1/clusters/c1/resources/activemq.topic/prices/messages', ({ request }) => {
        urls.push(new URL(request.url).pathname);
        return HttpResponse.json({ affectedCount: 1, node: 'n1' });
      }),
    );
    const user = userEvent.setup();
    renderWithProviders(
      <SendMessage
        clusterId="c1"
        subscriptionName="prices"
        targetId="activemq.topic/prices"
        subject='destination "prices"'
        opened
        onClose={() => {}}
      />,
    );

    await user.type(await screen.findByRole('textbox', { name: 'Content' }), 'hello');
    await user.click(screen.getByRole('button', { name: 'Send message' }));

    await waitFor(() => expect(urls).toEqual(['/api/v1/clusters/c1/resources/activemq.topic/prices/messages']));
  });
});
