import { afterEach, describe, expect, it, vi } from 'vitest';
import { act, screen, waitFor, within } from '@testing-library/react';
import { Notifications, notifications } from '@mantine/notifications';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';

import { paged } from '../../kernel/api/paging.ts';
import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { KAFKA_KINDS, KAFKA_SYSTEM } from '../../test/wire.ts';

vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useParams: () => ({ clusterId: 'k1' }),
  useNavigate: () => () => {},
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));

const { DeadLettersView } = await import('./DeadLettersView.tsx');

afterEach(() => act(() => notifications.clean()));

const AVAILABLE = { status: 'AVAILABLE', reason: 'ok', brokerXmlSnippet: null };

const topic = (name: string) => ({
  nodeId: 'n1',
  nodeName: '1',
  id: `kafka.topic/${name}`,
  kind: 'kafka.topic',
  kindLabel: { singular: 'Topic', plural: 'Topics' },
  name,
  delivery: ['PUBLISH_SUBSCRIBE'],
  subscriptionCount: 0,
  messageCount: 0,
  allowedActions: ['message:produce'],
});

const destination = (name: string, over: Record<string, unknown> = {}) => ({
  id: `kafka.topic/${name}`,
  kind: 'kafka.topic',
  kindLabel: { singular: 'Topic', plural: 'Topics' },
  name,
  purpose: 'dead-letter',
  subscriptions: [],
  source: 'broker',
  origins: ['kafka.topic/orders'],
  depth: 12,
  redrivenThrough: [],
  mappingId: null,
  ...over,
});

interface World {
  destinations?: unknown[];
  suggestions?: unknown[];
  permissions?: string[];
}

/** A Kafka cluster `k1`, signed in with `permissions`, whose dead letters, mappings and suggestions are `world`'s. */
function mockWorld({ destinations = [], suggestions = [], permissions = ['*'] }: World = {}) {
  server.use(
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'op',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions }],
      }),
    ),
    http.get('*/api/v1/clusters/k1', () =>
      HttpResponse.json({
        id: 'k1',
        name: 'events',
        description: null,
        system: KAFKA_SYSTEM,
        kinds: KAFKA_KINDS,
        views: ['dead-letters', 'transfers'],
        topology: { clusterId: 'k1', nodes: [] },
        capabilities: {
          managementRead: AVAILABLE,
          managementWrite: AVAILABLE,
          notifications: AVAILABLE,
          messageIo: AVAILABLE,
          slowConsumerDetection: AVAILABLE,
          versionGates: [],
        },
        health: { level: 'OK', reasons: [] },
      }),
    ),
    http.get('*/api/v1/clusters/k1/dead-letters', () => HttpResponse.json({ destinations, settingsAvailable: true })),
    http.get('*/api/v1/clusters/k1/dead-letters/mappings/suggestions', () =>
      HttpResponse.json({ data: suggestions, page: 1, pageSize: 500, count: suggestions.length, hasNext: false }),
    ),
    http.get('*/api/v1/clusters/k1/dead-letters/mappings', () =>
      HttpResponse.json({ data: [], page: 1, pageSize: 500, count: 0, hasNext: false }),
    ),
    http.get('*/api/v1/clusters/k1/destinations', () =>
      HttpResponse.json(paged([topic('orders'), topic('payments'), topic('orders.dlt'), topic('audit')])),
    ),
  );
}

const render = () =>
  renderWithProviders(
    <>
      <Notifications />
      <DeadLettersView />
    </>,
  );

const form = () => screen.findByRole('form', { name: 'Map a dead-letter topic' });

async function pick(user: ReturnType<typeof userEvent.setup>, f: HTMLElement, label: RegExp | string, option: string) {
  await user.click(within(f).getByLabelText(label));
  await user.click(await screen.findByRole('option', { name: option }));
}

describe('the dead-letter view of a Kafka cluster', () => {
  it('lists dead-letter topics with who named them, their origins, their depth and how far a re-drive went', async () => {
    mockWorld({
      destinations: [
        destination('orders.dlt', { redrivenThrough: [{ partition: 0, offset: 120 }] }),
        destination('payments.dlt', {
          source: 'operator',
          mappingId: 'm1',
          origins: ['kafka.topic/payments', 'kafka.topic/refunds'],
          depth: null,
        }),
      ],
    });
    render();

    expect(await screen.findByRole('heading', { level: 1, name: 'Dead letters' })).toBeInTheDocument();
    const grid = await screen.findByRole('grid', { name: 'Dead-letter topics' });
    expect(await within(grid).findByText('orders.dlt')).toBeInTheDocument();
    expect(within(grid).getByText('Declared by the broker')).toBeInTheDocument();
    expect(within(grid).getByText('Mapped by an operator')).toBeInTheDocument();
    expect(within(grid).getByText('payments, refunds')).toBeInTheDocument();
    expect(within(grid).getByText('12')).toBeInTheDocument();
    // An unknown depth is said to be unknown, never 0.
    expect(within(grid).getByText('Not known')).toBeInTheDocument();
    expect(within(grid).getByText('partition 0 to offset 120')).toBeInTheDocument();
    expect(within(grid).getByText('Not re-driven yet')).toBeInTheDocument();
  });

  it('offers Re-drive and Copy on each topic', async () => {
    mockWorld({ destinations: [destination('orders.dlt')] });
    render();

    expect(await screen.findByRole('button', { name: 'Re-drive orders.dlt' })).toBeEnabled();
    expect(screen.getByRole('button', { name: 'Copy orders.dlt to a topic' })).toBeEnabled();
  });

  it('says nothing is declared, teaches how to map one, and never guesses from a name', async () => {
    mockWorld();
    render();

    expect(await screen.findByText('No dead-letter topic is known')).toBeInTheDocument();
    // Said under the empty table and again where the mapping is made.
    expect(screen.getAllByText(/Rahdar never guesses from a topic's name/)).toHaveLength(2);
  });

  it('keeps a suggestion out of the list until it is mapped, and Use this only fills the form', async () => {
    mockWorld({
      suggestions: [{ deadLetter: 'kafka.topic/orders.dlt', origins: ['kafka.topic/orders'], pattern: '*.dlt' }],
    });
    let puts = 0;
    server.use(
      http.put('*/api/v1/clusters/k1/dead-letters/mappings', () => {
        puts += 1;
        return HttpResponse.json({});
      }),
    );
    const user = userEvent.setup();
    render();

    expect(await screen.findByText(/matches \*\.dlt/)).toBeInTheDocument();
    expect(within(screen.getByRole('grid', { name: 'Dead-letter topics' })).queryByText('orders.dlt')).toBeNull();
    await user.click(screen.getByRole('button', { name: 'Use the suggestion orders.dlt' }));

    const f = await form();
    await waitFor(() => expect(within(f).getByLabelText(/Dead-letter topic/)).toHaveValue('orders.dlt'));
    expect(puts).toBe(0);
  });
});

describe('the map form', () => {
  it('says what is missing beside each field on blur, and asks nothing of the server', async () => {
    mockWorld();
    let puts = 0;
    server.use(
      http.put('*/api/v1/clusters/k1/dead-letters/mappings', () => {
        puts += 1;
        return HttpResponse.json({});
      }),
    );
    const user = userEvent.setup();
    render();
    const f = await form();

    await user.click(within(f).getByRole('button', { name: 'Map dead-letter topic' }));

    expect(await within(f).findByText('Choose the dead-letter topic.')).toBeInTheDocument();
    expect(within(f).getByText('Choose at least one topic whose records land here.')).toBeInTheDocument();
    expect(puts).toBe(0);
  });

  it('refuses a dead-letter topic as its own origin, and clears the message once the cause is fixed', async () => {
    mockWorld();
    const user = userEvent.setup();
    render();
    const f = await form();

    await pick(user, f, /Dead-letter topic/, 'orders.dlt');
    await pick(user, f, /Origin topics/, 'orders.dlt');
    await user.click(within(f).getByRole('button', { name: 'Map dead-letter topic' }));
    expect(await within(f).findByText(/cannot be its own origin/)).toBeInTheDocument();

    // Fixing the dead-letter topic re-checks the pair: the message goes without another submit.
    await pick(user, f, /Dead-letter topic/, 'audit');
    await waitFor(() => expect(within(f).queryByText(/cannot be its own origin/)).toBeNull());
  });

  it('maps the topic and says it was mapped', async () => {
    mockWorld();
    const bodies: unknown[] = [];
    server.use(
      http.put('*/api/v1/clusters/k1/dead-letters/mappings', async ({ request }) => {
        bodies.push(await request.json());
        return HttpResponse.json({
          id: 'm1',
          deadLetter: 'kafka.topic/orders.dlt',
          origins: ['kafka.topic/orders'],
          redrivenThrough: [],
          createdBy: 'op',
          createdAt: '2026-12-05T10:00:00Z',
        });
      }),
    );
    const user = userEvent.setup();
    render();
    const f = await form();

    await pick(user, f, /Dead-letter topic/, 'orders.dlt');
    await pick(user, f, /Origin topics/, 'orders');
    await user.click(within(f).getByRole('button', { name: 'Map dead-letter topic' }));

    await waitFor(() =>
      expect(bodies).toEqual([{ deadLetter: 'kafka.topic/orders.dlt', origins: ['kafka.topic/orders'] }]),
    );
    expect(await screen.findByText(/Mapped dead-letter topic orders.dlt/)).toBeInTheDocument();
  });

  it("puts the server's unknown-topic problem beside the origins field", async () => {
    mockWorld();
    server.use(
      http.put('*/api/v1/clusters/k1/dead-letters/mappings', () =>
        HttpResponse.json(
          {
            type: 'https://rahdar.dev/problems/unknown-topic',
            title: 'Unknown topic',
            status: 400,
            detail: 'A topic does not exist.',
            code: 'unknown-topic',
            errors: [{ field: 'origins[0]', message: 'Topic orders does not exist on this cluster.' }],
          },
          { status: 400 },
        ),
      ),
    );
    const user = userEvent.setup();
    render();
    const f = await form();

    await pick(user, f, /Dead-letter topic/, 'orders.dlt');
    await pick(user, f, /Origin topics/, 'orders');
    await user.click(within(f).getByRole('button', { name: 'Map dead-letter topic' }));

    expect(await within(f).findByText('Topic orders does not exist on this cluster.')).toBeInTheDocument();
  });

  it('says beside the button why it cannot map without the permission', async () => {
    mockWorld({ permissions: ['message:read'] });
    render();
    const f = await form();

    const explain = await within(f).findByRole('button', { name: 'Why mapping a dead-letter topic is unavailable' });
    expect(within(f).getByRole('button', { name: 'Map dead-letter topic' })).toBeDisabled();
    await userEvent.setup().click(explain);
    expect(await screen.findByText(/Manage dead letters/)).toBeInTheDocument();
  });
});

describe('an operator mapping', () => {
  const mapped = destination('payments.dlt', {
    source: 'operator',
    mappingId: 'm1',
    origins: ['kafka.topic/payments'],
  });

  it('is removed after confirming, and the topic is not touched', async () => {
    mockWorld({ destinations: [mapped] });
    const deletes: string[] = [];
    server.use(
      http.delete('*/api/v1/clusters/k1/dead-letters/mappings/:id', ({ params }) => {
        deletes.push(String(params.id));
        return new HttpResponse(null, { status: 204 });
      }),
    );
    const user = userEvent.setup();
    render();

    await user.click(await screen.findByRole('button', { name: /^Actions for dead-letter topic payments.dlt/ }));
    await user.click(await screen.findByRole('menuitem', { name: /^Remove mapping/ }));
    const dialog = await screen.findByRole('dialog', { name: 'Remove this mapping?' });
    expect(within(dialog).getByText(/The topic and its records are not touched/)).toBeInTheDocument();
    expect(deletes).toHaveLength(0);
    await user.click(within(dialog).getByRole('button', { name: 'Remove mapping' }));

    await waitFor(() => expect(deletes).toEqual(['m1']));
  });

  it('is edited by filling the form with its origins', async () => {
    mockWorld({ destinations: [mapped] });
    const user = userEvent.setup();
    render();

    await user.click(await screen.findByRole('button', { name: /^Actions for dead-letter topic payments.dlt/ }));
    await user.click(await screen.findByRole('menuitem', { name: /^Edit mapping/ }));

    const f = await form();
    await waitFor(() => expect(within(f).getByLabelText(/Dead-letter topic/)).toHaveValue('payments.dlt'));
  });
});
