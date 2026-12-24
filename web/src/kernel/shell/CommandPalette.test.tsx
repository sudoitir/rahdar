import { ARTEMIS_SYSTEM, KAFKA_KINDS, KAFKA_SYSTEM, subscriptionId, subscriptionIdentity } from '../../test/wire.ts';
import { ledger } from '../../test/features.ts';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { spotlight } from '@mantine/spotlight';
import { http, HttpResponse } from 'msw';
import { screen, within, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';
import { manifestHandler } from '../../test/manifest.ts';
import { server } from '../../test/setup.ts';
import { paged } from '../api/paging.ts';

const navigate = vi.fn();
/** Where the mocked router says the address is: a cluster's page unless a test moves it to the estate. */
const place = vi.hoisted(() => ({ clusterId: 'c1' as string | undefined, open: undefined as string | undefined }));

vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => navigate,
  useParams: () => (place.clusterId ? { clusterId: place.clusterId } : {}),
  useLocation: () =>
    place.open
      ? { pathname: '/clusters/c1/subscriptions', search: { subscription: place.open } }
      : { pathname: place.clusterId ? '/clusters/c1/topology' : '/', search: {} },
}));

// Imported after the mock is registered.
const { CommandPalette } = await import('./CommandPalette.tsx');

const subscriptionRequests: string[] = [];

// The palette's open state is a module-level store, so a test that left it open would start the next one open.
afterEach(() => spotlight.close());

/** A Kafka cluster `c1` whose ledger says what it cannot do, as the cluster's own detail carries it. */
function mockKafkaLedger(states: Parameters<typeof ledger>[0]) {
  server.use(
    http.get('*/api/v1/clusters/c1', () =>
      HttpResponse.json({
        id: 'c1',
        name: 'prod-eu',
        system: KAFKA_SYSTEM,
        kinds: KAFKA_KINDS,
        topology: { clusterId: 'c1', nodes: [] },
        features: ledger(states, {}, 'kafka'),
        health: { level: 'OK', splitBrain: 'NONE', notes: [], credentialRejections: [] },
      }),
    ),
  );
}

const EVERY_ACTION = ['subscription:delete', 'subscription:update', 'subscription:pause', 'message:read'];

function mockApi(permissions: string[] = ['*'], allowedActions = EVERY_ACTION) {
  subscriptionRequests.length = 0;
  server.use(
    manifestHandler(),
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'op',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions }],
      }),
    ),
    http.get('*/api/v1/clusters', () =>
      HttpResponse.json(
        paged([
          {
            id: 'c1',
            name: 'prod-eu',
            description: null,
            system: ARTEMIS_SYSTEM,
            health: 'OK',
            nodeCount: 2,
            updatedAt: new Date().toISOString(),
          },
        ]),
      ),
    ),
    http.get('*/api/v1/clusters/c1/subscriptions', ({ request }) => {
      const url = new URL(request.url);
      subscriptionRequests.push(url.search);
      // As the server does: a name with a space in it is nobody's here.
      if (/\s/.test(url.searchParams.get('q') ?? '')) return HttpResponse.json(paged([]));
      return HttpResponse.json({
        data: [
          {
            ...subscriptionIdentity('ORDERS', 'ORDERS'),
            allowedActions,
            durable: true,
            backlog: { value: 7, accuracy: 'EXACT', reason: null, breakdown: false },
            totalConsumerCount: 1,
            totalDeliveringCount: 0,
            totalScheduledCount: 0,
            nodesPresent: 1,
            nodesTotal: 2,
            perNode: [],
          },
        ],
        count: 1,
        page: 1,
        pageSize: 50,
      });
    }),
  );
}

describe('acting from the palette', () => {
  afterEach(() => {
    place.open = undefined;
  });

  it("opens an action's own dialog for the subscription typed after it, and changes nothing itself", async () => {
    mockApi();
    const changed = vi.fn();
    server.use(http.post('*/api/v1/*', changed));
    const user = userEvent.setup();
    renderWithProviders(<CommandPalette />);
    await user.keyboard('{Control>}k{/Control}');
    await user.type(await screen.findByRole('textbox', { name: /Search views/ }), 'del ord');

    const row = await screen.findByRole('button', { name: /Delete subscription….*ORDERS/ });
    expect(screen.queryByRole('button', { name: /Edit configuration/ })).toBeNull();
    expect(subscriptionRequests.some((q) => q.includes('q=ord&') || q.endsWith('q=ord'))).toBe(true);

    await user.keyboard('{Enter}');
    await waitFor(() => expect(row).not.toBeInTheDocument());
    expect(await screen.findByRole('dialog', { name: /ORDERS/ })).toBeInTheDocument();
    expect(changed).not.toHaveBeenCalled();
  });

  it('offers what can be done to the open subscription before anything is typed', async () => {
    mockApi();
    place.open = subscriptionId('ORDERS');
    const user = userEvent.setup();
    renderWithProviders(<CommandPalette />);
    await user.keyboard('{Control>}k{/Control}');

    expect(await screen.findByRole('button', { name: /Delete subscription/ })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Copy subscription name/ })).toBeNull();
    await user.type(screen.getByRole('textbox', { name: /Search views/ }), 'copy');
    expect(await screen.findByRole('button', { name: /subscription name/ })).toBeInTheDocument();
  });

  it('shows an action the operator may not take with why, and explains it when chosen', async () => {
    mockApi(['*'], ['message:read']);
    const user = userEvent.setup();
    renderWithProviders(<CommandPalette />);
    await user.keyboard('{Control>}k{/Control}');
    await user.type(await screen.findByRole('textbox', { name: /Search views/ }), 'del ord');

    const row = await screen.findByRole('button', { name: /Delete subscription….*ORDERS · .+/ });
    await user.click(row);
    expect(
      await screen.findByRole('dialog', { name: /Why deleting this subscription is unavailable/ }),
    ).toBeInTheDocument();
  });
});

describe('CommandPalette', () => {
  it('opens on mod+K, filters, and navigates when an action is invoked', async () => {
    navigate.mockClear();
    mockApi();
    const user = userEvent.setup();
    renderWithProviders(<CommandPalette />);

    await user.keyboard('{Control>}k{/Control}');

    const search = await screen.findByRole('textbox', { name: /Search views/ });
    await user.type(search, 'prod-eu');

    const action = await screen.findByRole('button', { name: /prod-eu/i });
    await user.click(action);

    // Already on the Topology view, so the other cluster opens on the same view.
    expect(navigate).toHaveBeenCalledWith({ to: '/clusters/c1/topology', search: {} });
  });

  it('searches subscriptions only once the palette is open and two characters are typed, and opens the subscription', async () => {
    navigate.mockClear();
    mockApi();
    const user = userEvent.setup();
    renderWithProviders(<CommandPalette />);

    // Closed, the palette reads nothing.
    await new Promise((r) => setTimeout(r, 300));
    expect(subscriptionRequests).toEqual([]);

    await user.keyboard('{Control>}k{/Control}');
    const search = await screen.findByRole('textbox', { name: /Search views/ });
    await user.type(search, 'O');
    await new Promise((r) => setTimeout(r, 300));
    expect(subscriptionRequests).toEqual([]);
    await user.type(search, 'RDERS');

    const action = await screen.findByRole('button', { name: /^ORDERS/ });
    await user.click(action);

    expect(subscriptionRequests.every((q) => q.includes('q=ORDERS'))).toBe(true);
    expect(navigate).toHaveBeenCalledWith({
      to: '/clusters/c1/subscriptions',
      search: { subscription: subscriptionId('ORDERS') },
    });
  });

  it('offers to search the live views without reading them', async () => {
    navigate.mockClear();
    mockApi();
    const user = userEvent.setup();
    renderWithProviders(<CommandPalette />);

    await user.keyboard('{Control>}k{/Control}');
    await user.type(await screen.findByRole('textbox', { name: /Search views/ }), '10.4.2');
    await user.click(await screen.findByRole('button', { name: /Search connections for "10.4.2"/ }));
    expect(navigate).toHaveBeenCalledWith({ to: '/clusters/c1/connections', search: { q: '10.4.2' } });
  });

  it('lists a view the operator may not open as unavailable, with the reason', async () => {
    mockApi(['cluster:read']);
    const user = userEvent.setup();
    renderWithProviders(<CommandPalette />);

    await user.keyboard('{Control>}k{/Control}');
    await user.type(await screen.findByRole('textbox', { name: /Search views/ }), 'Audit');
    await screen.findByRole('button', { name: /Audit/ });
    await user.clear(screen.getByPlaceholderText(/jump to a view/i));
    await user.type(screen.getByPlaceholderText(/jump to a view/i), 'Transfers');
    const transfers = await screen.findByRole('button', { name: /Transfers/ });
    expect(transfers).toBeDisabled();
    expect(transfers).toHaveTextContent('Needs the message:read permission on this cluster');
  });

  it('finds a feature the cluster cannot do in its sidebar group, marked and explained, and opens why', async () => {
    navigate.mockClear();
    mockApi();
    mockKafkaLedger({
      'kafka.schemas': { label: 'Schemas', state: 'UNAVAILABLE', reason: 'No schema registry is configured.' },
    });
    const user = userEvent.setup();
    renderWithProviders(<CommandPalette />);

    await user.keyboard('{Control>}k{/Control}');
    await user.type(await screen.findByRole('textbox', { name: /Search views/ }), 'sche');

    const schemas = await screen.findByRole('button', { name: /Schemas/ });
    expect(schemas).toHaveTextContent('Not on this cluster');
    expect(schemas).toHaveTextContent('No schema registry is configured.');
    // Not disabled: choosing it is how the operator learns why. It sits under the heading the sidebar would show it in.
    expect(schemas).toBeEnabled();
    // Mantine draws a group's heading from a custom property of its box.
    expect(schemas.parentElement).toHaveAttribute('style', expect.stringContaining("'Configuration'"));

    await user.keyboard('{Enter}');
    expect(navigate).toHaveBeenCalledWith({ to: '/clusters/c1/settings?tab=supported-features&feature=kafka.schemas' });
  });

  it('ranks a hidden feature beside the real views by the same match: both start with the query', async () => {
    mockApi();
    mockKafkaLedger({ 'kafka.transactions': { label: 'Transactions', state: 'UNAVAILABLE', reason: 'Not enabled.' } });
    const user = userEvent.setup();
    renderWithProviders(<CommandPalette />);

    await user.keyboard('{Control>}k{/Control}');
    await user.type(await screen.findByRole('textbox', { name: /Search views/ }), 'tra');

    const transfers = await screen.findByRole('button', { name: /^Transfers/ });
    const transactions = await screen.findByRole('button', { name: /^Transactions/ });
    // A real view that starts with the query is not below the hidden one that starts with it too.
    expect(transfers.compareDocumentPosition(transactions) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it('lists no hidden feature for a one-character query, and asks for one more', async () => {
    mockApi();
    mockKafkaLedger({ 'kafka.schemas': { label: 'Schemas', state: 'UNAVAILABLE', reason: 'No schema registry.' } });
    const user = userEvent.setup();
    renderWithProviders(<CommandPalette />);

    await user.keyboard('{Control>}k{/Control}');
    await user.type(await screen.findByRole('textbox', { name: /Search views/ }), 's');

    expect(screen.queryByRole('button', { name: /Schemas/ })).toBeNull();
    expect(screen.getAllByRole('button', { name: /Settings/ }).length).toBeGreaterThan(0);
  });

  it('shows the g shortcut of a view as two flat keys', async () => {
    mockApi();
    mockKafkaLedger({});
    const user = userEvent.setup();
    renderWithProviders(<CommandPalette />);

    await user.keyboard('{Control>}k{/Control}');

    const topology = await screen.findByRole('button', { name: /Topology/ });
    expect(within(topology).getByText('g')).toBeInTheDocument();
    expect(within(topology).getByText('t')).toBeInTheDocument();
  });

  it('says nothing matches with the query in it', async () => {
    mockApi();
    const user = userEvent.setup();
    renderWithProviders(<CommandPalette />);

    await user.keyboard('{Control>}k{/Control}');
    await user.type(await screen.findByRole('textbox', { name: /Search views/ }), 'qqqqq');

    expect(await screen.findByText(/Nothing matches "qqqqq"/)).toBeInTheDocument();
  });
});

describe('CommandPalette on an estate page', () => {
  it("lists the estate's pages under their headings, with the pages visited there as Recent", async () => {
    place.clusterId = undefined;
    try {
      localStorage.setItem(
        'as:recents:estate',
        JSON.stringify([{ label: 'Inbox', to: '/inbox', search: {}, kind: 'Estate · Activity' }]),
      );
      localStorage.setItem(
        'as:recents:c1',
        JSON.stringify([{ label: 'Topology', to: '/clusters/c1/topology', search: {}, kind: 'View · Observe' }]),
      );
      mockApi();
      const user = userEvent.setup();
      renderWithProviders(<CommandPalette />);

      await user.keyboard('{Control>}k{/Control}');

      const recent = (await screen.findByText('Estate · Activity')).closest('button')!;
      expect(recent).toHaveTextContent('Inbox');
      expect(recent.parentElement).toHaveAttribute('style', expect.stringContaining("'Recent'"));
      // A recent row leads with an icon, as every other row does, so the labels share one start edge.
      expect(recent.querySelector('[data-position="left"] svg, .mantine-Spotlight-actionSection svg')).not.toBeNull();
      // The cluster's own recents are not the estate's, and no cluster view is offered here.
      expect(screen.queryByRole('button', { name: /^Topology/ })).toBeNull();
      expect(screen.getByRole('button', { name: /^Dashboard/ })).toBeInTheDocument();
    } finally {
      place.clusterId = 'c1';
    }
  });
});
