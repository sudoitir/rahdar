import {
  ARTEMIS_KINDS,
  destinationId,
  KAFKA_KINDS,
  KAFKA_SYSTEM,
  subscriptionId,
  subscriptionIdentity,
} from '../../test/wire.ts';
import { ledger } from '../../test/features.ts';
import { beforeEach, describe, expect, it, onTestFinished, vi } from 'vitest';
import { delay, http, HttpResponse } from 'msw';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';

let search: Record<string, unknown> = { q: 'orders' };
const navigate = vi.fn();
vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useParams: () => ({ clusterId: 'c1' }),
  useSearch: () => search,
  useNavigate: () => navigate,
  Link: ({
    children,
    to,
    search,
    'aria-label': label,
  }: {
    children: React.ReactNode;
    to?: string;
    search?: Record<string, string>;
    'aria-label'?: string;
  }) => (
    <a href={`${to ?? ''}?${new URLSearchParams(search ?? {})}`} aria-label={label}>
      {children}
    </a>
  ),
}));

// The drawer and the create form have their own tests; here they only show that the view opened them.
vi.mock('./SubscriptionDetailDrawer.tsx', () => ({
  SubscriptionDetailDrawer: ({
    subscription,
    missing,
    onClose,
  }: {
    subscription: { id: string; name: string } | null;
    missing?: string;
    onClose: () => void;
  }) =>
    subscription ? (
      <div role="dialog" aria-label="Subscription detail">
        <span>{subscription.name}</span>
        <span hidden>{subscription.id}</span>
        <button onClick={onClose}>Close detail</button>
      </div>
    ) : missing ? (
      <div role="dialog" aria-label={`Subscription not found: ${missing}`} />
    ) : null,
}));
vi.mock('./CreateSubscriptionForm.tsx', () => ({
  CreateSubscriptionForm: ({ opened }: { opened: boolean }) =>
    opened ? <div role="dialog" aria-label="New subscription form" /> : null,
}));

beforeEach(() => {
  search = { q: 'orders' };
  navigate.mockReset();
});

const { SubscriptionsView } = await import('./SubscriptionsView.tsx');

function subscription(name: string) {
  return {
    ...subscriptionIdentity(name, name),
    allowedActions: [
      'subscription:read',
      'subscription:pause',
      'subscription:update',
      'subscription:delete',
      'subscription:purge',
      'message:read',
      'message:move',
    ],
    durable: true,
    backlog: { value: 1, accuracy: 'EXACT', reason: null, breakdown: false },
    totalConsumerCount: 0,
    totalDeliveringCount: 0,
    totalScheduledCount: 0,
    nodesPresent: 1,
    nodesTotal: 1,
    paused: false,
    perNode: [],
  };
}

describe('SubscriptionsView selection', () => {
  it('offers to select every subscription matching the filter, and says when it has', async () => {
    server.use(
      http.get('*/api/v1/auth/me', () =>
        HttpResponse.json({
          id: 'u1',
          username: 'admin',
          mustChangePassword: false,
          grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['*'] }],
        }),
      ),
      http.get('*/api/v1/clusters/c1', () =>
        HttpResponse.json({ id: 'c1', name: 'c1', topology: { nodes: [] }, kinds: ARTEMIS_KINDS, features: ledger() }),
      ),
      // 140 match, one page of two is shown.
      http.get('*/api/v1/clusters/c1/subscriptions', () =>
        HttpResponse.json({
          data: [subscription('orders.a'), subscription('orders.b')],
          count: 140,
          page: 1,
          pageSize: 200,
        }),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(<SubscriptionsView />);

    await user.click(await screen.findByRole('checkbox', { name: 'Select all on this page' }));
    expect(screen.getByText('2 subscriptions selected')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Select all 140 subscriptions matching "orders"' }));
    expect(screen.getByText('All 140 subscriptions matching "orders" are selected.')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Clear selection' }));
    expect(screen.queryByRole('region', { name: 'Selected subscriptions' })).not.toBeInTheDocument();
  });
});

/** The pane beside the list, which offers what is in trouble and shows what was chosen. */
const pane = () => screen.findByRole('region', { name: 'The open subscription' });

function serve({
  subscriptions = [],
  count,
  permissions = ['*'],
  nodes = [],
  readOnly,
  refused,
}: {
  subscriptions?: ReturnType<typeof subscription>[];
  count?: number;
  permissions?: string[];
  nodes?: object[];
  /** The connection's account may not change the broker: the feature that does is not available. */
  readOnly?: string;
  /** The broker refuses the change to the connection's account. */
  refused?: string;
} = {}) {
  server.use(
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'admin',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions }],
      }),
    ),
    http.get('*/api/v1/clusters/c1', () =>
      HttpResponse.json({
        id: 'c1',
        name: 'c1',
        topology: { nodes },
        kinds: ARTEMIS_KINDS,
        features: ledger(
          (readOnly ?? refused)
            ? {
                'subscriptions.manage': {
                  state: refused ? 'REFUSED' : 'UNAVAILABLE',
                  access: 'WRITE',
                  label: 'Change subscriptions',
                  reason: readOnly ?? refused,
                },
              }
            : {},
        ),
      }),
    ),
    http.get('*/api/v1/clusters/c1/subscriptions', () =>
      HttpResponse.json({ data: subscriptions, count: count ?? subscriptions.length, page: 1, pageSize: 200 }),
    ),
  );
}

/** What `/me/access` says for someone who holds nothing on the cluster itself, and some rights through teams. */
function teamAccess({
  anywhere = [],
  createPatterns = { subscription: [], destination: [] },
}: {
  anywhere?: string[];
  createPatterns?: { subscription: string[]; destination: string[] };
} = {}) {
  return http.get('*/api/v1/me/access', ({ request }) => {
    const clusterId = new URL(request.url).searchParams.get('clusterId');
    return HttpResponse.json({
      permissions: [],
      anywhere,
      canSeeCluster: clusterId ? true : null,
      teams: [],
      createPatterns,
    });
  });
}

/** What the last navigate() call does to the destination it starts from. */
function nextSearch(prev: Record<string, unknown> = {}) {
  const call = navigate.mock.lastCall![0] as { search: (p: Record<string, unknown>) => Record<string, unknown> };
  return call.search(prev);
}

describe('SubscriptionsView rows', () => {
  it('says in words when a subscription is paused everywhere or only on some nodes, and stays quiet otherwise', async () => {
    search = {};
    serve({
      subscriptions: [
        { ...subscription('running'), durable: false },
        { ...subscription('all'), paused: true, perNode: [{ paused: true }, { paused: true }] },
        { ...subscription('some'), paused: true, perNode: [{ paused: true }, { paused: false }] },
      ] as never,
    });
    renderWithProviders(<SubscriptionsView />);

    const grid = await screen.findByRole('grid', { name: 'Subscriptions' });
    expect(await within(grid).findByText('Paused')).toBeInTheDocument();
    expect(within(grid).getByText('Paused on some nodes')).toBeInTheDocument();
    // Only what is not as usual is said of a row: one is lost at a restart, the other two are not.
    expect(within(grid).getAllByText('not durable')).toHaveLength(1);
    expect(within(grid).getByText('running').parentElement).toHaveTextContent('running not durable');
    expect(screen.getByRole('textbox', { name: 'Filter subscriptions' })).toHaveAttribute(
      'placeholder',
      'Filter 3 subscriptions',
    );
  });

  it('says on how many nodes a subscription is only where the system reads node by node', async () => {
    search = { subscription: subscriptionId('whole') };
    const perNode = [{ nodeId: 'n1', nodeName: 'broker-1', consumerCount: 0, deliveringCount: 0, messageCount: 1 }];
    serve({
      subscriptions: [
        { ...subscription('part'), nodesTotal: 3, perNode },
        { ...subscription('whole'), nodesTotal: 3, clusterWide: true, perNode },
      ] as never,
    });
    renderWithProviders(<SubscriptionsView />);

    expect(await screen.findByRole('rowheader', { name: 'part on 1 of 3 nodes' })).toBeInTheDocument();
    expect(screen.getByRole('rowheader', { name: 'whole' })).toBeInTheDocument();
    // Nor does the pane put its figures on the member they are filed under.
    expect(within(await pane()).queryByText('broker-1')).not.toBeInTheDocument();
    expect(within(await pane()).getByText('Consumers')).toBeInTheDocument();
  });

  it('says a queue bound to no destination has none, instead of repeating its own name', async () => {
    search = {};
    serve({ subscriptions: [{ ...subscription('orders'), destination: null }] as never });
    renderWithProviders(<SubscriptionsView />);

    const grid = await screen.findByRole('grid', { name: 'Subscriptions' });
    expect(await within(grid).findAllByText('orders')).toHaveLength(1);
    expect(within(await pane()).getByText('Destination').nextSibling).toHaveTextContent('None');
  });

  it('puts the sort in the destination and starts again at the first page', async () => {
    search = {};
    serve({ subscriptions: [subscription('a')] });
    const user = userEvent.setup();
    renderWithProviders(<SubscriptionsView />);

    await screen.findByRole('grid', { name: 'Subscriptions' });
    await user.click(within(screen.getByRole('columnheader', { name: /Waiting/ })).getByRole('button'));

    expect(nextSearch({ page: 3, q: 'x' })).toEqual({ page: undefined, q: 'x', sort: 'depth' });
  });

  it('pages through a long list and leaves the page out of the destination on the first', async () => {
    search = { page: 2 };
    serve({ subscriptions: [subscription('a')], count: 450 });
    const user = userEvent.setup();
    renderWithProviders(<SubscriptionsView />);

    expect(await screen.findByText('201–400 of 450 subscriptions')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Next' }));
    expect(nextSearch({ q: 'x' })).toEqual({ q: 'x', page: 3 });
    await user.click(screen.getByRole('button', { name: 'Previous' }));
    expect(nextSearch({ q: 'x' })).toEqual({ q: 'x', page: undefined });
  });

  it('writes the typed filter into the destination once typing pauses, and resets the page', async () => {
    search = {};
    serve({ subscriptions: [subscription('a')] });
    const user = userEvent.setup();
    renderWithProviders(<SubscriptionsView />);

    await user.type(await screen.findByRole('textbox', { name: 'Filter subscriptions' }), 'ord');

    await waitFor(() => expect(navigate).toHaveBeenCalled());
    expect(nextSearch({ page: 5 })).toEqual({ page: undefined, q: 'ord' });
  });

  it('points a cluster with one named destination kind at where those destinations are listed', async () => {
    search = {};
    // Who asks decides what an empty list says, so the account is answered too.
    serve();
    server.use(
      http.get('*/api/v1/clusters/c1', () =>
        HttpResponse.json({
          id: 'c1',
          name: 'c1',
          system: KAFKA_SYSTEM,
          kinds: KAFKA_KINDS,
          topology: { nodes: [] },
          features: ledger({}, {}, 'kafka'),
        }),
      ),
      http.get('*/api/v1/clusters/c1/subscriptions', () =>
        HttpResponse.json({ data: [], count: 0, page: 1, pageSize: 200, hasNext: false }),
      ),
    );
    renderWithProviders(<SubscriptionsView />);

    const link = await screen.findByRole('link', { name: 'Destinations' });
    expect(link).toHaveAttribute('href', expect.stringContaining('/clusters/c1/destinations'));
    expect(link.parentElement).toHaveTextContent(/topics under Destinations\s?\.$/);
  });

  it('states why the subscriptions could not be listed instead of showing an empty grid', async () => {
    search = {};
    server.use(
      http.get('*/api/v1/clusters/c1/subscriptions', () =>
        HttpResponse.json({ title: 'Listing failed', detail: 'No node answered.' }, { status: 502 }),
      ),
    );
    renderWithProviders(<SubscriptionsView />);

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Rahdar failed to complete the request');
    expect(within(alert).getByRole('button', { name: 'Retry' })).toBeInTheDocument();
    // The failure stands in place of the rows, not of the view: the filter is still there.
    expect(screen.getByRole('textbox', { name: 'Filter subscriptions' })).toBeInTheDocument();
    expect(within(screen.getByRole('grid', { name: 'Subscriptions' })).queryAllByRole('row')).toHaveLength(1);
  });
});

describe('SubscriptionsView the open subscription', () => {
  it('puts the clicked subscription in the destination, and opens the one the destination names', async () => {
    search = {};
    serve({ subscriptions: [{ ...subscription('orders.a'), destination: destinationId('orders') }] });
    const user = userEvent.setup();
    const { unmount } = renderWithProviders(<SubscriptionsView />);

    const row = await screen.findByRole('rowheader', { name: 'orders.a on orders' });
    await user.click(within(row).getByText('orders.a'));
    expect(nextSearch({ q: 'x', pane: 'closed' })).toEqual({
      q: 'x',
      subscription: subscriptionId('orders.a'),
      pane: undefined,
    });
    unmount();

    search = { subscription: subscriptionId('orders.a') };
    const shown = renderWithProviders(<SubscriptionsView />);
    expect(within(await pane()).getByRole('heading', { name: 'orders.a' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Close orders.a' }));
    expect(nextSearch({ q: 'x', subscription: subscriptionId('orders.a') })).toEqual({
      q: 'x',
      subscription: undefined,
      pane: 'closed',
    });
    // The keyboard goes on from the list, not from the top of the page.
    expect(screen.getByRole('grid', { name: 'Subscriptions' })).toContainElement(document.activeElement as HTMLElement);
    shown.unmount();

    // The configuration and history are one step further, at an address of their own.
    search = { subscription: subscriptionId('orders.a'), pane: 'details' };
    renderWithProviders(<SubscriptionsView />);
    const dialog = await screen.findByRole('dialog', { name: 'Subscription detail' });
    expect(dialog).toHaveTextContent('orders.a');
    await user.click(within(dialog).getByRole('button', { name: 'Close detail' }));
    expect(nextSearch({ ...search })).toEqual({ subscription: subscriptionId('orders.a'), pane: undefined });
  });

  it('looks up a subscription named by the destination that is not on the loaded page', async () => {
    search = { subscription: subscriptionId('elsewhere') };
    server.use(
      http.get('*/api/v1/auth/me', () =>
        HttpResponse.json({ id: 'u1', username: 'admin', mustChangePassword: false, grants: [] }),
      ),
      http.get('*/api/v1/clusters/c1', () =>
        HttpResponse.json({ id: 'c1', name: 'c1', topology: { nodes: [] }, kinds: ARTEMIS_KINDS, features: ledger() }),
      ),
      http.get('*/api/v1/clusters/c1/subscriptions', ({ request }) => {
        const asked = new URL(request.url).searchParams.get('q');
        return HttpResponse.json({
          data: asked === 'elsewhere' ? [subscription('elsewhere')] : [subscription('orders.a')],
          count: 1,
          page: 1,
          pageSize: 200,
        });
      }),
    );
    renderWithProviders(<SubscriptionsView />);

    expect(within(await pane()).getByRole('heading', { name: 'elsewhere' })).toBeInTheDocument();
  });

  it('offers what is in trouble until the pane is closed, and says so when the subscription cannot be looked up', async () => {
    search = {};
    serve({ subscriptions: [{ ...subscription('calm'), totalConsumerCount: 2 }, subscription('alone')] });
    const { unmount } = renderWithProviders(<SubscriptionsView />);
    expect(within(await pane()).getByRole('heading', { name: 'alone' })).toBeInTheDocument();
    const [, first, second] = screen.getAllByRole('row');
    expect(first).toHaveTextContent(/^alone.*No consumers/);
    expect(second).toHaveTextContent(/^calm/);
    unmount();

    search = { pane: 'closed' };
    const closed = renderWithProviders(<SubscriptionsView />);
    await screen.findByText('alone');
    expect(screen.queryByRole('region', { name: 'The open subscription' })).not.toBeInTheDocument();
    closed.unmount();

    search = { subscription: subscriptionId('lost') };
    server.use(
      http.get('*/api/v1/clusters/c1/subscriptions', ({ request }) =>
        new URL(request.url).searchParams.get('q') === 'lost'
          ? HttpResponse.json({ title: 'Listing failed', detail: 'No node answered.' }, { status: 502 })
          : HttpResponse.json({ data: [subscription('alone')], count: 1, page: 1, pageSize: 200 }),
      ),
    );
    renderWithProviders(<SubscriptionsView />);
    expect(within(await pane()).getByRole('alert')).toBeInTheDocument();
  });

  it('marks the subscription an alert names, however the rule names it, and says when alerts and rates are not known', async () => {
    search = {};
    serve({ subscriptions: ['orders.a', 'orders.b'].map((n) => ({ ...subscription(n), totalConsumerCount: 2 })) });
    server.use(
      http.get('*/api/v1/clusters/c1/alerts/firing', () =>
        HttpResponse.json({
          data: [
            { seq: 1, ruleName: 'Backlog growing', subjectKey: 'subscription:orders.b', startedAt: 1_790_000_000_000 },
          ],
          count: 1,
          page: 1,
          pageSize: 50,
          hasNext: false,
        }),
      ),
      http.get('*/api/v1/clusters/c1/consumer-health', () =>
        HttpResponse.json({ title: 'Unavailable', detail: 'No node answered.' }, { status: 502 }),
      ),
    );
    renderWithProviders(<SubscriptionsView />);
    expect(within(await pane()).getByRole('heading', { name: 'orders.b' })).toBeInTheDocument();
    expect(screen.getByText(/Alert since .*: Backlog growing/)).toBeInTheDocument();
    expect(await screen.findByText('Rates could not be read')).toBeInTheDocument();
  });

  const healthOf = (name: string) => ({
    ...subscriptionIdentity(name, name),
    subscription: subscriptionId(name),
    verdict: 'HEALTHY',
    depth: 1,
    consumers: 2,
    delivering: 0,
    scheduled: 0,
    paused: false,
    addRate: 5,
    ackRate: 5,
    netRate: 0,
  });

  it('keeps the pane on the subscription whose menu is open, though a refresh puts another first', async () => {
    search = {};
    const [alpha, beta] = [subscription('alpha'), subscription('beta')];
    serve({ subscriptions: [alpha, beta] });
    const user = userEvent.setup();
    const { client } = renderWithProviders(<SubscriptionsView />);
    await user.click(within(await pane()).getByRole('button', { name: 'Actions for alpha' }));
    const menu = await screen.findByRole('menu', { name: 'Actions for alpha' });

    serve({ subscriptions: [beta] });
    await act(() => client.invalidateQueries());
    await waitFor(() => expect(screen.queryByRole('rowheader', { name: /alpha/ })).not.toBeInTheDocument());
    expect(within(await pane()).getByRole('heading', { name: 'alpha' })).toBeInTheDocument();
    await user.click(within(menu).getByRole('menuitem', { name: /Delete subscription/ }));
    expect(await screen.findByRole('dialog', { name: 'Delete alpha' })).toBeInTheDocument();
    // With the menu closed the pane goes on with what is in trouble now.
    expect(await screen.findByRole('heading', { name: 'beta', hidden: true })).toBeInTheDocument();
  });

  it('asks for the rates of the rows it lists, wherever they stand, and says which it has not', async () => {
    search = { q: 'orders', sort: 'name', page: 3 };
    const asked: Record<string, string>[] = [];
    serve({ subscriptions: [subscription('orders.a'), subscription('orders.b')], count: 402 });
    server.use(
      http.get('*/api/v1/clusters/c1/consumer-health', ({ request }) => {
        asked.push(Object.fromEntries(new URL(request.url).searchParams));
        return HttpResponse.json({ data: [healthOf('orders.a')], count: 402, page: 3, pageSize: 200, hasNext: false });
      }),
    );
    renderWithProviders(<SubscriptionsView />);
    expect(await screen.findByText(/No rates for 1 of these/)).toBeInTheDocument();
    // One page of the same size, in the list's own order under health's name for it.
    expect(asked).toEqual([{ q: 'orders', sort: 'subscription', page: '3', size: '200' }]);
    expect(screen.getByRole('columnheader', { name: /In \/s/ })).toBeInTheDocument();
  });

  it('gives no column to rates that the system reports for nobody', async () => {
    search = {};
    serve({ subscriptions: [{ ...subscription('orders.a'), totalConsumerCount: 2 }] });
    server.use(
      http.get('*/api/v1/clusters/c1/consumer-health', () =>
        HttpResponse.json({
          data: [{ ...healthOf('orders.a'), addRate: null, ackRate: null, netRate: null }],
          count: 1,
          page: 1,
          pageSize: 200,
          hasNext: false,
        }),
      ),
    );
    renderWithProviders(<SubscriptionsView />);
    expect(await screen.findByText('Unknown')).toBeInTheDocument();
    expect(screen.queryByRole('columnheader', { name: /In \/s/ })).not.toBeInTheDocument();
  });

  it('reads as many alerts as one page gives, and says when there are more', async () => {
    search = {};
    let size: string | null = null;
    serve({ subscriptions: [{ ...subscription('orders.a'), totalConsumerCount: 2 }] });
    server.use(
      http.get('*/api/v1/clusters/c1/alerts/firing', ({ request }) => {
        size = new URL(request.url).searchParams.get('size');
        const data = Array.from({ length: 500 }, (_, i) => ({
          seq: i,
          ruleName: 'Backlog growing',
          subjectKey: `subscription:${i === 499 ? 'orders.a' : `other.${i}`}`,
          startedAt: 1_790_000_000_000,
        }));
        return HttpResponse.json({ data, count: 730, page: 1, pageSize: 500, hasNext: true });
      }),
    );
    renderWithProviders(<SubscriptionsView />);
    expect(within(await pane()).getByRole('heading', { name: 'orders.a' })).toBeInTheDocument();
    expect(screen.getByText(/Only the first 500 alerts are shown/)).toBeInTheDocument();
    expect(size).toBe('500');
  });
});

describe('SubscriptionsView selection', () => {
  it('picks and unpicks rows, and the page checkbox picks and unpicks them all', async () => {
    search = {};
    serve({ subscriptions: [subscription('orders.a'), subscription('orders.b')] });
    const user = userEvent.setup();
    renderWithProviders(<SubscriptionsView />);

    await user.click(await screen.findByRole('checkbox', { name: 'Select row orders.a::orders.a::ANYCAST' }));
    expect(screen.getByText('1 subscription selected')).toBeInTheDocument();
    await user.click(screen.getByRole('checkbox', { name: 'Select row orders.a::orders.a::ANYCAST' }));
    expect(screen.queryByRole('region', { name: 'Selected subscriptions' })).not.toBeInTheDocument();

    await user.click(screen.getByRole('checkbox', { name: 'Select all on this page' }));
    expect(screen.getByText('2 subscriptions selected')).toBeInTheDocument();
    // Every subscription is on this page, so there is nothing more to offer to select.
    expect(screen.queryByRole('button', { name: /Select all 2 subscriptions/ })).not.toBeInTheDocument();
    await user.click(screen.getByRole('checkbox', { name: 'Deselect all on this page' }));
    expect(screen.queryByRole('region', { name: 'Selected subscriptions' })).not.toBeInTheDocument();
  });

  it('turns "all matching" back into the names on this page when one row is changed', async () => {
    search = {};
    serve({ subscriptions: [subscription('orders.a'), subscription('orders.b')], count: 140 });
    const user = userEvent.setup();
    renderWithProviders(<SubscriptionsView />);

    await user.click(await screen.findByRole('checkbox', { name: 'Select all on this page' }));
    await user.click(screen.getByRole('button', { name: 'Select all 140 subscriptions on this cluster' }));
    expect(screen.getByText('All 140 subscriptions on this cluster are selected.')).toBeInTheDocument();

    await user.click(screen.getByRole('checkbox', { name: 'Select row orders.a::orders.a::ANYCAST' }));
    expect(screen.getByText('1 subscription selected')).toBeInTheDocument();

    // One of the two was dropped, so the whole page is no longer picked and there is nothing to widen.
    expect(screen.queryByRole('button', { name: /Select all 140 subscriptions/ })).not.toBeInTheDocument();
  });

  it('forgets the selection when the filter changes, since it was made under another set of subscriptions', async () => {
    search = {};
    serve({ subscriptions: [subscription('orders.a')] });
    const user = userEvent.setup();
    const { rerender } = renderWithProviders(<SubscriptionsView />);

    await user.click(await screen.findByRole('checkbox', { name: 'Select row orders.a::orders.a::ANYCAST' }));
    expect(screen.getByText('1 subscription selected')).toBeInTheDocument();

    search = { q: 'orders' };
    rerender(<SubscriptionsView />);
    await waitFor(() =>
      expect(screen.queryByRole('region', { name: 'Selected subscriptions' })).not.toBeInTheDocument(),
    );
  });
});

describe('SubscriptionsView empty grid', () => {
  it('says the filter emptied it, and clears the filter from the destination', async () => {
    search = { q: 'zzz' };
    serve();
    const user = userEvent.setup();
    renderWithProviders(<SubscriptionsView />);

    expect(await screen.findByText('No subscription matches "zzz"')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Clear filters' }));

    expect(nextSearch({ q: 'zzz', page: 2 })).toEqual({ q: undefined, page: undefined });
    expect(screen.getByRole('textbox', { name: 'Filter subscriptions' })).toHaveValue('');
  });

  it('does not write a half-typed filter back after the filter was cleared', async () => {
    search = { q: 'zzz' };
    serve();
    // Time is driven, not waited for: the filter's debounce has to have expired, however loaded the machine.
    vi.useFakeTimers({ shouldAdvanceTime: true });
    onTestFinished(() => {
      vi.useRealTimers();
    });
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
    renderWithProviders(<SubscriptionsView />);

    await screen.findByText('No subscription matches "zzz"');
    await user.type(screen.getByRole('textbox', { name: 'Filter subscriptions' }), 'a');
    await user.click(screen.getByRole('button', { name: 'Clear filters' }));
    await act(() => vi.advanceTimersByTimeAsync(1_000));

    expect(navigate).toHaveBeenCalledOnce();
    expect(nextSearch({ q: 'zzz', page: 2 })).toEqual({ q: undefined, page: undefined });
  });

  it('says one unreachable node makes this an incomplete view rather than an empty cluster', async () => {
    search = {};
    serve({ nodes: [{ endpoints: [{ name: 'node-a', lastError: 'connection refused' }, { name: 'node-b' }] }] });
    renderWithProviders(<SubscriptionsView />);

    expect(await screen.findByText('node-a could not be reached')).toBeInTheDocument();
    expect(screen.getByText(/Some nodes didn't answer\. Results may be missing/)).toBeInTheDocument();
    expect(screen.queryByText('No subscriptions yet')).not.toBeInTheDocument();
  });

  it('names how many nodes are unreachable, and which', async () => {
    search = {};
    serve({
      nodes: [
        { endpoints: [{ name: 'node-a', lastError: 'refused' }] },
        { endpoints: [{ name: 'node-b', lastError: 'timeout' }] },
      ],
    });
    renderWithProviders(<SubscriptionsView />);

    expect(await screen.findByText('2 nodes could not be reached')).toBeInTheDocument();
    expect(screen.getByText(/Some nodes didn't answer\. Results may be missing/)).toBeInTheDocument();
    const nodes = screen.getByRole('list', { name: 'Nodes that could not be reached' });
    expect(
      within(nodes)
        .getAllByRole('listitem')
        .map((li) => li.textContent),
    ).toEqual(['node-a', 'node-b']);
  });

  it('teaches what a subscription is when there is none, and offers to create the first where allowed', async () => {
    search = {};
    serve();
    const user = userEvent.setup();
    renderWithProviders(<SubscriptionsView />);

    expect(await screen.findByText('No subscriptions yet')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Create the first subscription' }));
    expect(await screen.findByRole('dialog', { name: 'New subscription form' })).toBeInTheDocument();
  });

  it('keeps creating the first subscription visible and disabled, with why, when the broker refuses the account', async () => {
    search = {};
    serve({ refused: 'The broker refused this for the account.' });
    const user = userEvent.setup();
    renderWithProviders(<SubscriptionsView />);

    await waitFor(async () =>
      expect(await screen.findByRole('button', { name: 'Create the first subscription' })).toBeDisabled(),
    );
    await user.click(screen.getByRole('button', { name: 'Why creating the first subscription is unavailable' }));
    expect(await screen.findByText('The broker refused this for the account.')).toBeInTheDocument();
  });

  it('does not offer to create the first subscription where the cluster cannot', async () => {
    search = {};
    serve({ readOnly: 'Not on this cluster.' });
    renderWithProviders(<SubscriptionsView />);

    expect(await screen.findByText('No subscriptions yet')).toBeInTheDocument();
    await waitFor(() =>
      expect(screen.queryByRole('button', { name: 'Create the first subscription' })).not.toBeInTheDocument(),
    );
  });

  it('does not offer to create the first subscription to someone who may not', async () => {
    search = {};
    serve({ permissions: ['subscription:read'] });
    renderWithProviders(<SubscriptionsView />);

    expect(await screen.findByText('No subscriptions yet')).toBeInTheDocument();
    // The cluster's rights arrive after the page; until they do, creating is offered.
    await waitFor(() =>
      expect(screen.queryByRole('button', { name: 'Create the first subscription' })).not.toBeInTheDocument(),
    );
  });
});

describe('SubscriptionsView ownership and teams', () => {
  it('shows each subscription with the team that owns it, as a link to the team, and says when none does', async () => {
    search = {};
    serve({
      subscriptions: [
        { ...subscription('orders.in'), ownerTeam: { id: 't1', name: 'Orders' } },
        subscription('legacy.in'),
      ] as never,
    });
    renderWithProviders(<SubscriptionsView />);

    const grid = await screen.findByRole('grid', { name: 'Subscriptions' });
    const owner = await within(grid).findByRole('link', { name: 'Owner: team Orders' });
    expect(owner).toHaveAttribute('href', expect.stringContaining('/admin'));
    expect(owner).toHaveAttribute('href', expect.stringContaining('team=t1'));
    expect(within(grid).getByText('No owner')).toBeInTheDocument();
  });

  it("says there are no subscriptions in the caller's teams when they reach subscriptions only through a team", async () => {
    search = {};
    serve({ permissions: [] });
    server.use(teamAccess({ anywhere: ['subscription:read'] }));
    renderWithProviders(<SubscriptionsView />);

    expect(await screen.findByText('No subscriptions in your teams on this cluster')).toBeInTheDocument();
  });

  it('says the caller is in no team on the cluster, and whom to ask, when they reach nothing', async () => {
    search = {};
    serve({ permissions: [] });
    server.use(teamAccess());
    renderWithProviders(<SubscriptionsView />);

    expect(await screen.findByText("You're not in any team on this cluster")).toBeInTheDocument();
    expect(screen.getByText(/Ask a platform administrator to add you to a team/)).toBeInTheDocument();
  });

  it('turns the open subscription into the not-found state when it is no longer in what the caller can list', async () => {
    search = { subscription: 'orders.in' };
    serve({ subscriptions: [] });
    renderWithProviders(<SubscriptionsView />);

    expect(await screen.findByRole('dialog', { name: 'Subscription not found: orders.in' })).toBeInTheDocument();
  });
});

describe('SubscriptionsView creating a subscription', () => {
  it('opens the create form from New subscription', async () => {
    search = {};
    serve({ subscriptions: [subscription('a')] });
    const user = userEvent.setup();
    renderWithProviders(<SubscriptionsView />);

    await user.click(await screen.findByRole('button', { name: 'New subscription' }));

    expect(await screen.findByRole('dialog', { name: 'New subscription form' })).toBeInTheDocument();
  });

  it('does not offer New subscription to a read-only operator, who has nothing to create with', async () => {
    search = {};
    serve({ subscriptions: [subscription('a')], permissions: ['subscription:read'] });
    renderWithProviders(<SubscriptionsView />);

    // While grants load the control is offered; it goes once they say the caller can create nowhere.
    await waitFor(() => expect(screen.queryByRole('button', { name: 'New subscription' })).not.toBeInTheDocument());
    expect(
      screen.queryByRole('button', { name: 'Why creating a subscription is unavailable' }),
    ).not.toBeInTheDocument();
  });

  it('offers New subscription to a team member whose patterns let them create, though no grant does', async () => {
    search = {};
    serve({ subscriptions: [subscription('a')], permissions: [] });
    server.use(
      teamAccess({
        anywhere: ['subscription:read'],
        createPatterns: { subscription: ['orders.#'], destination: ['orders.#'] },
      }),
    );
    renderWithProviders(<SubscriptionsView />);

    await screen.findByRole('grid', { name: 'Subscriptions' });
    await waitFor(() => expect(screen.getByRole('button', { name: 'New subscription' })).toBeEnabled());
    // Settled: the answer is the team's patterns, not the loading state's benefit of the doubt.
    await new Promise((resolve) => setTimeout(resolve, 50));
    expect(screen.getByRole('button', { name: 'New subscription' })).toBeEnabled();
  });

  it('leaves create out when the broker connection cannot write, and lists the reason in Supported features', async () => {
    search = {};
    serve({ subscriptions: [subscription('a')], readOnly: 'Management is read-only on this broker.' });
    renderWithProviders(<SubscriptionsView />);

    expect(await screen.findByRole('heading', { level: 1, name: 'Subscriptions' })).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('button', { name: 'New subscription' })).not.toBeInTheDocument());
    expect(
      screen.queryByRole('button', { name: /Why creating a subscription is unavailable/ }),
    ).not.toBeInTheDocument();
  });
});

describe('SubscriptionsView page structure', () => {
  it('is one page with a single h1 naming the view', async () => {
    search = {};
    serve({ subscriptions: [subscription('a')] });
    renderWithProviders(<SubscriptionsView />);

    expect(await screen.findByRole('heading', { level: 1, name: 'Subscriptions' })).toBeInTheDocument();
    expect(screen.getAllByRole('heading', { level: 1 })).toHaveLength(1);
  });

  it('does not say there are no subscriptions while the first page is still loading', async () => {
    search = {};
    serve();
    server.use(http.get('*/api/v1/clusters/c1/subscriptions', async () => delay('infinite')));
    renderWithProviders(<SubscriptionsView />);

    await screen.findByRole('grid', { name: 'Subscriptions' });
    expect(screen.queryByText(/^No subscriptions$/)).not.toBeInTheDocument();
    expect(screen.queryByText('No subscriptions yet')).not.toBeInTheDocument();
  });

  it('never nests a button inside another, when creating is not allowed and the selection bar is shown', async () => {
    search = {};
    // Creating is not allowed by the account's grants: New subscription stays, disabled, and its explanation hangs off
    // beside it, never inside it.
    serve({ subscriptions: [subscription('a')], permissions: ['subscription:read', 'cluster:read'] });
    const { container } = renderWithProviders(<SubscriptionsView />);

    await screen.findByRole('grid', { name: 'Subscriptions' });
    await waitFor(() => expect(container.querySelector('button button')).toBeNull());
    const bar = screen.queryByRole('region', { name: 'Selected subscriptions' });
    expect(bar?.closest('button') ?? null).toBeNull();
    expect(bar?.querySelector('button button') ?? null).toBeNull();
  });
});

describe('SubscriptionsView with a subscription named like markup', () => {
  it('shows the name as text and builds no element from it', async () => {
    const name = '<img src=x onerror=alert(1)><script>alert(2)</script>';
    search = {};
    serve({ subscriptions: [subscription(name)] });
    renderWithProviders(<SubscriptionsView />);

    const cells = await screen.findAllByRole('rowheader');
    expect(cells.some((cell) => cell.textContent?.includes(name))).toBe(true);
    expect(document.body.querySelector('script, img, [onerror]')).toBeNull();
  });
});

describe('SubscriptionsView on a Kafka cluster', () => {
  const row = {
    ...subscription('billing'),
    id: 'kafka.group-topic/billing/orders',
    kind: 'kafka.group-topic',
    kindLabel: { singular: 'Group on topic', plural: 'Groups on topics' },
    destination: 'kafka.topic/orders',
    totalConsumerCount: 2,
    backlog: { value: 12, accuracy: 'ESTIMATE', reason: 'The end offset moves while it is read.', breakdown: true },
  };

  function asKafka(subscriptions: object[] = [row], kinds: readonly object[] = KAFKA_KINDS) {
    search = {};
    serve({ subscriptions: subscriptions as ReturnType<typeof subscription>[] });
    server.use(
      http.get('*/api/v1/clusters/c1', () =>
        HttpResponse.json({
          id: 'c1',
          name: 'events',
          system: KAFKA_SYSTEM,
          topology: { nodes: [] },
          kinds,
          features: ledger({}, {}, 'kafka'),
        }),
      ),
    );
  }

  it('heads the page with the kind label and lists group, topic, lag and members', async () => {
    asKafka();
    renderWithProviders(<SubscriptionsView />);

    expect(await screen.findByRole('heading', { level: 1, name: 'Groups on topics' })).toBeInTheDocument();
    const grid = screen.getByRole('grid', { name: 'Groups on topics' });
    for (const name of ['Group', 'Lag', 'State', 'Members']) {
      expect(within(grid).getByRole('columnheader', { name })).toBeInTheDocument();
    }
    for (const name of ['Type', 'Durable', 'In flight']) {
      expect(within(grid).queryByRole('columnheader', { name })).not.toBeInTheDocument();
    }
    // The topic stands beside the group, which is one on each topic it reads.
    const [, cells] = within(grid).getAllByRole('row');
    expect(within(cells).getByRole('rowheader', { name: 'billing on orders' })).toBeInTheDocument();
    expect(within(cells).getByRole('gridcell', { name: /≈\s12/ })).toBeInTheDocument();
    expect(within(cells).getByRole('gridcell', { name: '2' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'New subscription' })).not.toBeInTheDocument();
    expect(screen.queryByRole('dialog', { name: 'New subscription form' })).not.toBeInTheDocument();
    expect(screen.queryByLabelText(/ring size/i)).not.toBeInTheDocument();
  });

  it('does not offer create, even when the kind lists it, and does not open an Artemis form', async () => {
    const kinds = KAFKA_KINDS.map((k) =>
      k.id === 'kafka.group-topic' ? { ...k, verbs: [...k.verbs, 'create', 'delete'] } : k,
    );
    asKafka([row], kinds);
    renderWithProviders(<SubscriptionsView />);

    expect(await screen.findByRole('heading', { level: 1, name: 'Groups on topics' })).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('button', { name: 'New group on topic' })).not.toBeInTheDocument());
    expect(screen.queryByRole('dialog', { name: 'New subscription form' })).not.toBeInTheDocument();
  });

  it('says a group appears only after a committed offset or a live assignment', async () => {
    asKafka([]);
    renderWithProviders(<SubscriptionsView />);

    expect(await screen.findByText(/committed offset or a live assignment/)).toBeInTheDocument();
    expect(screen.getByText(/Others are on Consumer groups/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Create the first subscription' })).not.toBeInTheDocument();
  });

  it('does not offer to delete a group on a topic from the row, nor to remove members', async () => {
    const kinds = KAFKA_KINDS.map((k) => (k.id === 'kafka.group-topic' ? { ...k, verbs: [...k.verbs, 'delete'] } : k));
    asKafka([row], kinds);
    const user = userEvent.setup();
    renderWithProviders(<SubscriptionsView />);

    await user.click(await screen.findByRole('button', { name: 'Actions for billing' }));
    const menu = await screen.findByRole('menu', { name: 'Actions for billing' });
    await waitFor(() =>
      expect(within(menu).queryByRole('menuitem', { name: /Delete subscription/ })).not.toBeInTheDocument(),
    );
    expect(screen.queryByRole('dialog', { name: /Delete billing/ })).not.toBeInTheDocument();
  });
});

describe('SubscriptionsView on a group that reads two topics', () => {
  const row = (topic: string) => ({
    ...subscription('billing'),
    id: `kafka.group-topic/billing/${topic}`,
    kind: 'kafka.group-topic',
    destination: `kafka.topic/${topic}`,
  });

  it('finds the one the address names by its id, and says when that topic has no such group', async () => {
    search = { subscription: 'kafka.group-topic/billing/payments' };
    serve({ subscriptions: [row('orders'), row('payments')] });
    const { unmount } = renderWithProviders(<SubscriptionsView />);
    const opened = within(await pane());
    expect(opened.getByRole('heading', { name: 'billing' })).toBeInTheDocument();
    expect(opened.getByText('Destination').nextSibling).toHaveTextContent('payments');
    unmount();

    search = { subscription: 'kafka.group-topic/billing/shipping' };
    renderWithProviders(<SubscriptionsView />);
    expect(
      await screen.findByRole('dialog', { name: 'Subscription not found: kafka.group-topic/billing/shipping' }),
    ).toBeInTheDocument();
  });
});
