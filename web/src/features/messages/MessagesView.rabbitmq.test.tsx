import { afterEach, describe, expect, it, vi } from 'vitest';
import { ledger } from '../../test/features.ts';
import { http, HttpResponse } from 'msw';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';
import { EventSourceStub, server } from '../../test/setup.ts';
import { RABBITMQ_KINDS, RABBITMQ_SYSTEM } from '../../test/wire.ts';

let subscriptionName = 'rabbitmq.classic-queue/orders';
let searchState: Record<string, unknown> = {};
const searchListeners = new Set<() => void>();
afterEach(() => {
  searchState = {};
});

vi.mock('@tanstack/react-router', async (importOriginal) => {
  const { useSyncExternalStore } = await import('react');
  return {
    ...(await importOriginal<typeof import('@tanstack/react-router')>()),
    useParams: () => ({ clusterId: 'r1', subscriptionName }),
    useSearch: () =>
      useSyncExternalStore(
        (listener) => {
          searchListeners.add(listener);
          return () => searchListeners.delete(listener);
        },
        () => searchState,
      ),
    useNavigate: () => (options: { search?: unknown }) => {
      if (typeof options.search === 'function') searchState = options.search(searchState);
      searchListeners.forEach((listener) => listener());
    },
    Link: ({ children }: { children: React.ReactNode }) => <a>{children}</a>,
  };
});

const { MessagesView } = await import('./MessagesView.tsx');

/** A RabbitMQ cluster; every request to a queue's messages is recorded. */
function mockRabbit(states: Parameters<typeof ledger>[0] = {}) {
  const seen: URL[] = [];
  server.use(
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'op',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['*'] }],
      }),
    ),
    http.get('*/api/v1/clusters/r1', () =>
      HttpResponse.json({
        id: 'r1',
        name: 'events',
        description: null,
        system: RABBITMQ_SYSTEM,
        topology: { clusterId: 'r1', nodes: [] },
        kinds: RABBITMQ_KINDS,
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
    http.get('*/api/v1/clusters/r1/resources/*/messages', ({ request }) => {
      seen.push(new URL(request.url));
      return HttpResponse.json({
        data: [
          {
            position: '0',
            type: 0,
            durable: true,
            priority: 0,
            timestamp: 1_790_000_000_000,
            expiration: 0,
            size: 12,
            bodyPreview: 'value-0',
            bodyTruncated: false,
            propertyCount: 0,
            redactions: [],
            tombstone: false,
          },
        ],
        count: 1,
        page: 1,
        pageSize: 200,
        hasNext: false,
        node: null,
        log: { partition: 0, start: 0, end: 1, next: null, retentionMoved: false, uncommittedHidden: false },
      });
    }),
  );
  return seen;
}

/** The record is listed; the pane beside the list repeats its body. */
const listed = () => waitFor(() => within(screen.getByRole('grid', { name: 'Messages' })).getByText('value-0'));

describe('MessagesView on a RabbitMQ cluster', () => {
  it('replaces the page with why the cluster cannot browse, with the driver reason, and asks for no messages', async () => {
    subscriptionName = 'rabbitmq.stream/orders';
    const seen = mockRabbit({
      'messages.browse': {
        state: 'UNAVAILABLE',
        label: 'Browse messages',
        reason: 'A classic queue cannot be read without consuming.',
      },
    });
    renderWithProviders(<MessagesView />);

    expect(await screen.findByText('Not on this cluster')).toBeInTheDocument();
    expect(screen.getByText('A classic queue cannot be read without consuming.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Send' })).not.toBeInTheDocument();
    expect(seen).toHaveLength(0);
  });

  it("falls back to the kind's refusal when the driver gave no reason", async () => {
    subscriptionName = 'rabbitmq.quorum-queue/orders';
    const seen = mockRabbit();
    renderWithProviders(<MessagesView />);

    expect(await screen.findByText('RabbitMQ quorum queues cannot be browsed.')).toBeInTheDocument();
    expect(seen).toHaveLength(0);
  });

  it('reads a stream as one log: no partition choice, headed by the kind', async () => {
    subscriptionName = 'rabbitmq.stream/orders';
    const seen = mockRabbit();
    renderWithProviders(<MessagesView />);

    await listed();
    expect(seen[0].searchParams.get('partition')).toBe('0');
    expect(screen.queryByRole('textbox', { name: 'Partition' })).not.toBeInTheDocument();
    expect(screen.queryByRole('combobox', { name: 'Partition' })).not.toBeInTheDocument();
    expect(screen.getByRole('combobox', { name: 'Start from' })).toBeInTheDocument();
    expect(screen.getByText('Stream, 1 record')).toBeInTheDocument();
  });

  it('goes on through a stream by its offsets, in both directions', async () => {
    subscriptionName = 'rabbitmq.stream/orders';
    searchState = { from: 'offset', value: '600' };
    const seen = mockRabbit();
    server.use(
      http.get('*/api/v1/clusters/r1/resources/*/messages', ({ request }) => {
        seen.push(new URL(request.url));
        const at = Number(new URL(request.url).searchParams.get('value'));
        return HttpResponse.json({
          data: [{ position: String(at), size: 1, timestamp: null, bodyPreview: `value-${at}`, redactions: [] }],
          count: null,
          page: 1,
          pageSize: 200,
          hasNext: true,
          node: null,
          log: { partition: 0, start: 0, end: 900, next: at + 1, retentionMoved: false, uncommittedHidden: false },
        });
      }),
    );
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);
    await user.click(await screen.findByRole('button', { name: 'Next records, from offset 601' }));
    await user.click(await screen.findByRole('button', { name: 'Earlier records, from offset 401' }));
    await waitFor(() => expect(seen.at(-1)!.searchParams.get('value')).toBe('401'));
    expect(seen.at(-1)!.searchParams.get('partition')).toBe('0');
  });

  it('follows a stream from its end, and says the end is an estimate', async () => {
    subscriptionName = 'rabbitmq.stream/orders';
    mockRabbit();
    server.use(
      http.post('*/api/v1/clusters/r1/resources/rabbitmq.stream/orders/messages/tail', () =>
        HttpResponse.json({ ticket: 't-1', partitions: [0] }),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);
    await listed();

    await user.click(screen.getByRole('switch', { name: 'Follow' }));
    await waitFor(() => expect(EventSourceStub.instances).toHaveLength(1));
    act(() => EventSourceStub.emit('caughtUp', {}));

    expect(await screen.findByText(/RabbitMQ can only estimate this end/)).toBeInTheDocument();
    expect(EventSourceStub.instances[0].url).toContain('/rabbitmq.stream/orders/messages/tail/stream');
  });

  it('offers no Follow on a queue, which cannot be read without consuming', async () => {
    subscriptionName = 'rabbitmq.quorum-queue/orders';
    mockRabbit();
    renderWithProviders(<MessagesView />);

    await screen.findByText('RabbitMQ quorum queues cannot be browsed.');
    expect(screen.queryByRole('switch', { name: 'Follow' })).not.toBeInTheDocument();
  });
});
