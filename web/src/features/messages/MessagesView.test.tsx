import { afterEach, describe, expect, it, vi } from 'vitest';
import { ledger } from '../../test/features.ts';
import { http, HttpResponse } from 'msw';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Notifications, notifications } from '@mantine/notifications';

import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { holdButton } from '../../test/hold.ts';
import { ARTEMIS_KINDS } from '../../test/wire.ts';

// The destination is state here, as it is in the app: the open message lives in it (`?message=`).
let searchState: Record<string, unknown> = {};
const searchListeners = new Set<() => void>();
afterEach(() => {
  searchState = {};
  act(() => notifications.clean());
});

vi.mock('@tanstack/react-router', async (importOriginal) => {
  const { useSyncExternalStore } = await import('react');
  return {
    ...(await importOriginal<typeof import('@tanstack/react-router')>()),
    useParams: () => ({ clusterId: 'c1', subscriptionName: 'PHASE3.SRC' }),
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

function endpoint(id: string, name: string, lastError: string | null = null) {
  return {
    id,
    name,
    artemisNodeId: 'NID',
    jolokiaUrl: `http://${name}:8161/jolokia`,
    coreUrl: null,
    haRole: 'PRIMARY',
    state: 'STARTED',
    active: name === 'primary',
    replicaSync: null,
    version: '2.44.0',
    versionSupport: 'SUPPORTED',
    lastError,
    lastSeenAt: null,
    urlSource: 'SEED',
    urlProblem: null,
    coreUrlManual: false,
    manageable: true,
  };
}

/** Who the caller is: everything, unless a test narrows it. */
function signedInWith(permissions: string[]) {
  server.use(
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'op',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions }],
      }),
    ),
  );
}

function mockCluster(endpoints: ReturnType<typeof endpoint>[]) {
  signedInWith(['*']);
  server.use(
    http.get('*/api/v1/clusters/c1', () =>
      HttpResponse.json({
        id: 'c1',
        name: 'prod',
        description: null,
        topology: {
          clusterId: 'c1',
          nodes: [{ artemisNodeId: 'NID', splitBrain: 'NONE', replicationBehind: false, endpoints }],
        },
        kinds: ARTEMIS_KINDS,
        features: ledger({
          'events.live': { state: 'UNKNOWN', reason: 'phase 4' },
          'request-reply': { state: 'UNKNOWN', reason: 'phase 4' },
        }),
        health: {
          clusterId: 'c1',
          level: 'OK',
          liveEndpointNames: [],
          splitBrain: 'NONE',
          replicationBehind: false,
          notes: [],
        },
      }),
    ),
    http.get('*/api/v1/clusters/c1/resources/artemis.queue/PHASE3.SRC/messages', () =>
      HttpResponse.json({ data: [], count: 0, page: 1, pageSize: 200, node: endpoints[0].id }),
    ),
  );
}

describe('MessagesView', () => {
  it('keeps the page current on its own, without an operator pressing refresh', async () => {
    // A subscription changes under the operator: a browse that only ever loads once
    // shows an arrangement of the subscription that stopped being true when it drew.
    vi.useFakeTimers({ shouldAdvanceTime: true });
    let browses = 0;
    try {
      mockCluster([endpoint('n1', 'primary')]);
      server.use(
        http.get('*/api/v1/clusters/c1/resources/artemis.queue/PHASE3.SRC/messages', () => {
          browses += 1;
          return HttpResponse.json({ data: [], count: 0, page: 1, pageSize: 200, node: 'n1' });
        }),
      );
      const { unmount } = renderWithProviders(<MessagesView />);
      await vi.waitFor(() => expect(browses).toBe(1));

      await vi.advanceTimersByTimeAsync(11_000);
      await vi.waitFor(() => expect(browses).toBeGreaterThan(1));
      unmount();
    } finally {
      vi.useRealTimers();
    }
  });

  it('is one page named by its subscription, with the way back to all subscriptions', async () => {
    mockCluster([endpoint('n1', 'primary')]);
    renderWithProviders(<MessagesView />);

    expect(await screen.findByRole('heading', { level: 1, name: 'PHASE3.SRC' })).toBeInTheDocument();
    expect(screen.getAllByRole('heading', { level: 1 })).toHaveLength(1);
    expect(within(screen.getByRole('navigation', { name: 'Breadcrumb' })).getByText('Subscriptions')).toBeVisible();
    expect(await screen.findByRole('grid', { name: 'Messages' })).toBeInTheDocument();
  });

  it('says the cluster cannot browse messages, with its reason, instead of listing a page it cannot read', async () => {
    mockCluster([endpoint('n1', 'primary')]);
    server.use(
      http.get('*/api/v1/clusters/c1', () =>
        HttpResponse.json({
          id: 'c1',
          name: 'prod',
          description: null,
          topology: { clusterId: 'c1', nodes: [] },
          kinds: ARTEMIS_KINDS,
          features: ledger({
            'messages.browse': {
              state: 'UNAVAILABLE',
              label: 'Browse messages',
              reason: 'The broker refused message I/O.',
            },
            'messages.send': { state: 'UNAVAILABLE', reason: 'The broker refused message I/O.' },
          }),
          health: {
            clusterId: 'c1',
            level: 'OK',
            liveEndpointNames: [],
            splitBrain: 'NONE',
            replicationBehind: false,
            notes: [],
          },
        }),
      ),
    );
    renderWithProviders(<MessagesView />);

    expect(await screen.findByText('Not on this cluster')).toBeInTheDocument();
    expect(screen.getByText('The broker refused message I/O.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Send' })).not.toBeInTheDocument();
  });

  it('hides the node selector when the subscription is served by a single endpoint', async () => {
    mockCluster([endpoint('n1', 'primary')]);
    renderWithProviders(<MessagesView />);

    expect(await screen.findByText('PHASE3.SRC')).toBeInTheDocument();
    expect(screen.queryAllByLabelText('Node to browse')).toHaveLength(0);
  });

  it('shows the node selector when there is more than one manageable endpoint', async () => {
    mockCluster([endpoint('n1', 'primary'), endpoint('n2', 'backup')]);
    renderWithProviders(<MessagesView />);

    expect(await screen.findByText('PHASE3.SRC')).toBeInTheDocument();
    await vi.waitFor(() => expect(screen.getAllByLabelText('Node to browse').length).toBeGreaterThan(0));
  });

  it('states an unavailable total instead of showing zero', async () => {
    mockCluster([endpoint('n1', 'primary')]);
    server.use(
      http.get('*/api/v1/clusters/c1/resources/artemis.queue/PHASE3.SRC/messages', () =>
        HttpResponse.json({
          data: [],
          count: null,
          countUnavailable: 'the broker did not answer the count in time',
          page: 1,
          pageSize: 200,
          node: 'n1',
        }),
      ),
    );
    renderWithProviders(<MessagesView />);

    expect(
      await screen.findByText(/total unavailable — the broker did not answer the count in time/),
    ).toBeInTheDocument();
    expect(screen.getByText(/page 1 · total unavailable/)).toBeInTheDocument();
    expect(screen.queryByText(/^0 messages/)).not.toBeInTheDocument();
  });

  it('marks a bounded browse as a window, with the broker limit and the setting that widens it, and keeps the total', async () => {
    mockCluster([endpoint('n1', 'primary')]);
    server.use(
      http.get('*/api/v1/clusters/c1/resources/artemis.queue/PHASE3.SRC/messages', () =>
        HttpResponse.json({
          data: [],
          count: 5000,
          page: 1,
          pageSize: 200,
          node: 'n1',
          bound: {
            reason: 'The broker returns at most 400 messages of a browse.',
            remedy: { text: 'Raise maxBrowsePageSize on the broker.' },
          },
        }),
      ),
    );
    renderWithProviders(<MessagesView />);

    expect(await screen.findByText('This page is a window of the queue')).toBeInTheDocument();
    expect(screen.getByText('The broker returns at most 400 messages of a browse.')).toBeInTheDocument();
    expect(screen.getByText('Raise maxBrowsePageSize on the broker.')).toBeInTheDocument();
    expect(screen.getByText(/5,000 messages/)).toBeInTheDocument();
  });

  it('says the next action when the subscription has no messages, and clears the selector when one emptied it', async () => {
    mockCluster([endpoint('n1', 'primary')]);
    const { unmount } = renderWithProviders(<MessagesView />);
    expect(await screen.findByText('This subscription has no messages')).toBeInTheDocument();
    expect(screen.getByText('Send adds one.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Clear filters' })).not.toBeInTheDocument();
    unmount();

    searchState = { filter: "region = 'eu'" };
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);
    expect(await screen.findByText('No message matches this selector')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Clear filters' }));
    await vi.waitFor(() => expect(searchState).toMatchObject({ filter: undefined, page: undefined }));
  });

  it('names a node that did not answer instead of presenting an empty subscription', async () => {
    mockCluster([endpoint('n1', 'primary', 'connection refused')]);
    renderWithProviders(<MessagesView />);

    expect(await screen.findByText('No messages could be listed')).toBeInTheDocument();
    expect(
      within(screen.getByRole('list', { name: 'Nodes that could not be reached' })).getByText('primary'),
    ).toBeVisible();
  });

  it('states why the page could not be read, with a retry, in place of the rows', async () => {
    mockCluster([endpoint('n1', 'primary')]);
    server.use(
      http.get('*/api/v1/clusters/c1/resources/artemis.queue/PHASE3.SRC/messages', () =>
        HttpResponse.json({ title: 'Cluster unreachable', detail: 'No node answered.' }, { status: 502 }),
      ),
    );
    renderWithProviders(<MessagesView />);

    const alert = await screen.findByRole('alert');
    expect(within(alert).getByText('Rahdar failed to complete the request')).toBeInTheDocument();
    expect(within(alert).getByRole('button', { name: 'Retry' })).toBeInTheDocument();
    expect(screen.queryByText('This subscription has no messages')).not.toBeInTheDocument();
  });

  it('keeps Send and Purge visible but disabled, with the reason, for an operator who may only read', async () => {
    mockCluster([endpoint('n1', 'primary')]);
    signedInWith(['message:read']);
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);

    await user.click(await screen.findByRole('button', { name: 'Actions' }));
    const purge = await screen.findByRole('menuitem', { name: /^Purge subscription/ });
    await vi.waitFor(() => expect(purge).toHaveAttribute('aria-disabled', 'true'));
    expect(screen.getByRole('button', { name: 'Send' })).toBeDisabled();

    await user.click(purge);
    const why = await screen.findByRole('dialog', { name: 'Why purging this subscription is unavailable' });
    expect(why).toHaveTextContent('You do not have the "Purge subscriptions" permission');
    await user.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    await user.click(screen.getByRole('button', { name: 'Why sending a message is unavailable' }));
    expect(await screen.findByText(/You do not have the "Send messages" permission/)).toBeInTheDocument();
  });

  it('opens a message whose id is not a number from the address, asking for exactly that id', async () => {
    const id = 'ID:host-1234-1:1:1:1:7';
    searchState = { message: id };
    mockCluster([endpoint('n1', 'primary')]);
    const asked: string[] = [];
    server.use(
      http.get('*/api/v1/clusters/c1/resources/artemis.queue/PHASE3.SRC/messages/:id', ({ params }) => {
        asked.push(decodeURIComponent(String(params.id)));
        return HttpResponse.json({
          position: id,
          type: 3,
          durable: true,
          priority: 4,
          timestamp: 1789847475826,
          expiration: 0,
          size: 5,
          groupId: null,
          correlationId: null,
          bodyPreview: 'order',
          bodyTruncated: false,
          propertyCount: 0,
          redactions: [],
          userId: null,
          body: 'order',
          bodyEncoding: 'TEXT',
          contentType: null,
          observedLimitBytes: null,
          node: 'n1',
          stringProperties: {},
          intProperties: {},
          longProperties: {},
          doubleProperties: {},
          booleanProperties: {},
          withheld: [],
        });
      }),
    );
    renderWithProviders(<MessagesView />);

    expect(await screen.findByRole('dialog', { name: `Message ${id}` })).toBeInTheDocument();
    await vi.waitFor(() => expect(asked).toContain(id));
  });

  it('renders every message of a populated page and opens the one clicked', async () => {
    const summary = (messageId: number, body: string, truncated = false) => ({
      position: String(messageId),
      type: 3,
      durable: true,
      priority: 4,
      timestamp: 1789847475826 + messageId,
      expiration: 0,
      size: body.length,
      groupId: null,
      correlationId: null,
      bodyPreview: body,
      bodyTruncated: truncated,
      propertyCount: 1,
      redactions: [],
    });
    mockCluster([endpoint('n1', 'primary'), endpoint('n2', 'secondary')]);
    server.use(
      http.get('*/api/v1/clusters/c1/resources/artemis.queue/PHASE3.SRC/messages', () =>
        HttpResponse.json({
          data: [summary(101, 'order A-1'), summary(102, 'order A-2', true), summary(103, 'order A-3')],
          count: 3,
          countUnavailable: null,
          page: 1,
          pageSize: 200,
          node: 'n2',
        }),
      ),
      http.get('*/api/v1/clusters/c1/resources/artemis.queue/PHASE3.SRC/messages/102', () =>
        HttpResponse.json({
          ...summary(102, 'order A-2', true),
          userId: null,
          body: 'order A-2',
          bodyEncoding: 'TEXT',
          contentType: null,
          observedLimitBytes: null,
          node: 'n2',
          stringProperties: { orderId: 'A-2' },
          intProperties: {},
          longProperties: {},
          doubleProperties: {},
          booleanProperties: {},
          withheld: [],
        }),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);

    // The count and the node it was read from — the second endpoint, not the first listed.
    expect(await screen.findByText('3 messages, read from secondary')).toBeInTheDocument();
    const rows = await screen.findAllByRole('row');
    // Row 0 is the header.
    expect(rows).toHaveLength(4);
    expect(within(rows[1]).getByText('order A-1')).toBeInTheDocument();
    expect(within(rows[2]).getByText('order A-2')).toBeInTheDocument();
    expect(within(rows[2]).getByText('(cut short)')).toBeInTheDocument();
    expect(within(rows[3]).getByText('order A-3')).toBeInTheDocument();
    expect(screen.queryByText('This subscription has no messages')).not.toBeInTheDocument();

    await user.click(within(rows[2]).getByText('order A-2'));

    const pane = screen.getByRole('region', { name: 'The open record' });
    expect(within(pane).getByRole('heading', { name: '102' })).toBeInTheDocument();
    expect(await within(pane).findByText('A-2')).toBeInTheDocument();
    expect(searchState).toMatchObject({ record: '102' });

    // Everything it carries is one step further, at an address of its own.
    await user.click(within(pane).getByRole('button', { name: 'Details' }));
    const drawer = await screen.findByRole('dialog', { name: 'Message 102' });
    expect(await within(drawer).findByText('A-2')).toBeInTheDocument();
  });

  it('pages through a queue, and reads smaller pages when the broker cut one short, from the same message', async () => {
    const seen: URLSearchParams[] = [];
    mockCluster([endpoint('n1', 'primary')]);
    server.use(
      http.get('*/api/v1/clusters/c1/resources/artemis.queue/PHASE3.SRC/messages', ({ request }) => {
        const asked = new URL(request.url).searchParams;
        seen.push(asked);
        const size = Number(asked.get('size'));
        const from = (Number(asked.get('page') ?? 1) - 1) * size;
        // The broker sends 60 at most: its byte budget.
        const data = Array.from({ length: Math.min(size, 60) }, (_, i) => ({
          position: String(from + i),
          durable: true,
          priority: 4,
          timestamp: 1789847475826,
          expiration: 0,
          size: 100_000,
          bodyPreview: `m-${from + i}`,
          bodyTruncated: false,
          propertyCount: 0,
          redactions: [],
        }));
        return HttpResponse.json({
          data,
          count: 500,
          page: Number(asked.get('page') ?? 1),
          pageSize: size,
          hasNext: true,
          truncated: size > 60,
          node: 'n1',
        });
      }),
    );
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);

    expect(await screen.findByText('page 1 of 3')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Previous' })).toBeDisabled();
    await user.click(screen.getByRole('button', { name: 'Next' }));
    expect(await screen.findByText('page 2 of 3')).toBeInTheDocument();
    expect(screen.getByText(/Cut short after 60 messages/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Pages of 50' }));
    // Message 200 opened page 2 of 200, and opens page 5 of 50.
    await waitFor(() => expect(seen.at(-1)!.get('page')).toBe('5'));
    expect(seen.at(-1)!.get('size')).toBe('50');
    expect(await screen.findByText('page 5 of 10')).toBeInTheDocument();
    expect(screen.queryByText(/Cut short/)).not.toBeInTheDocument();
  });

  it('gives the fields of JSON messages a column each, and says in the pane what is not as usual', async () => {
    const summary = (position: string, extra: object) => ({
      position,
      type: 3,
      durable: true,
      priority: 4,
      timestamp: 1789847475826,
      expiration: 0,
      size: 40,
      groupId: null,
      correlationId: null,
      bodyPreview: '{"state":"new","amount":12}',
      bodyTruncated: false,
      propertyCount: 1,
      redactions: [],
      ...extra,
    });
    mockCluster([endpoint('n1', 'primary')]);
    server.use(
      http.get('*/api/v1/clusters/c1/resources/artemis.queue/PHASE3.SRC/messages', () =>
        HttpResponse.json({
          data: [
            summary('1', { durable: false, priority: 9, correlationId: 'corr-1' }),
            // Dropped whole by a rule: its marker is not a list of values.
            summary('2', { bodyPreview: '[dropped card data]' }),
          ],
          count: 2,
          page: 1,
          pageSize: 200,
          node: 'n1',
        }),
      ),
      http.get('*/api/v1/clusters/c1/resources/artemis.queue/PHASE3.SRC/messages/1', () =>
        HttpResponse.json({
          ...summary('1', {}),
          body: null,
          bodyEncoding: 'TEXT',
          node: 'n1',
          stringProperties: { region: 'eu', ssn: '[redacted national id]' },
          intProperties: { attempt: 2 },
          longProperties: {},
          doubleProperties: {},
          booleanProperties: {},
          redactions: [
            {
              location: 'PROPERTY',
              path: 'ssn',
              dataClass: 'ID',
              label: 'national id',
              action: 'REDACT',
              clear: false,
            },
          ],
          withheld: [{ location: 'BODY', reason: 'The body is not text, so no rule can read it.' }],
        }),
      ),
    );
    renderWithProviders(<MessagesView />);

    const grid = await screen.findByRole('grid', { name: 'Messages' });
    expect(await within(grid).findByRole('columnheader', { name: 'state' })).toBeInTheDocument();
    expect(within(grid).getByRole('gridcell', { name: '12' })).toBeInTheDocument();
    expect(within(grid).getByText('[dropped card data]')).toBeInTheDocument();

    const pane = within(screen.getByRole('region', { name: 'The open record' }));
    const said = (term: string) => pane.getByText(term).nextSibling;
    expect(said('Durable')).toHaveTextContent('No');
    expect(said('Priority')).toHaveTextContent('9');
    expect(said('Correlation ID')).toHaveTextContent('corr-1');
    await pane.findByText('Properties');
    expect(said('ssn')).toHaveTextContent('Masked');
    expect(said('attempt')).toHaveTextContent('2');
    expect(pane.getByText('Body withheld')).toBeInTheDocument();
  });

  it('opens the actions from the keyboard and hands the focus back', async () => {
    mockCluster([endpoint('n1', 'primary')]);
    server.use(
      // More than none, so that a selector has something to match; the page itself could not be listed.
      http.get('*/api/v1/clusters/c1/resources/artemis.queue/PHASE3.SRC/messages', () =>
        HttpResponse.json({ data: [], count: 3, page: 1, pageSize: 200, node: 'n1' }),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);
    await screen.findByText(/^3 messages/);
    const actions = await screen.findByRole('button', { name: 'Actions' });
    actions.focus();
    await user.keyboard('{Enter}');
    const menu = await screen.findByRole('menu', { name: 'Actions' });
    await waitFor(() => expect(menu).toContainElement(document.activeElement as HTMLElement));
    // What destroys stands by itself, last, as in a row's menu.
    const destroy = within(menu).getByRole('group', { name: 'Destroy' });
    const names = within(destroy)
      .getAllByRole('menuitem')
      .map((item) => item.textContent);
    expect(names).toEqual(['Delete by selector…', 'Expire by selector…', 'Purge subscription…']);
    expect(within(menu).queryByRole('button')).not.toBeInTheDocument();
    await user.keyboard('{Escape}');
    await waitFor(() => expect(actions).toHaveFocus());

    // So does a dialog that one of the items opened.
    await user.click(actions);
    await user.click(await screen.findByRole('menuitem', { name: 'Delete by selector…' }));
    await screen.findByRole('dialog', { name: 'Delete by selector' });
    await user.keyboard('{Escape}');
    await waitFor(() => expect(actions).toHaveFocus());
  });
});

describe('the purge estimate', () => {
  it('states an estimate that could not be taken, and still lets the purge be armed', async () => {
    mockCluster([endpoint('n1', 'primary')]);
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/PHASE3.SRC:purge', () =>
        HttpResponse.json(
          { title: 'The broker did not answer', detail: 'The node timed out after 5s.' },
          { status: 504 },
        ),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);

    await user.click(await screen.findByRole('button', { name: 'Actions' }));
    await user.click(await screen.findByRole('menuitem', { name: /^Purge subscription/ }));
    const dialog = await screen.findByRole('dialog', { name: /^Purge subscription/ });

    // An absent number reads as zero — the failure is stated instead.
    expect(await within(dialog).findByText(/The node timed out after 5s\./)).toBeInTheDocument();
    expect(within(dialog).queryByText(/Estimating current depth/)).not.toBeInTheDocument();

    // And the confirmation is not left disabled with no reason given.
    await vi.waitFor(() => expect(within(dialog).getByRole('button', { name: 'Purge subscription' })).toBeEnabled());
  });
});

describe('a purge the system refuses', () => {
  it('names the cause from the system, and leaves the confirmation disabled with it', async () => {
    mockCluster([endpoint('n1', 'primary')]);
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/PHASE3.SRC:purge', () =>
        HttpResponse.json(
          {
            title: 'Failed precondition',
            detail: 'The group has 2 members (consumer-1, consumer-2). Stop them before purging.',
          },
          { status: 409 },
        ),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);

    await user.click(await screen.findByRole('button', { name: 'Actions' }));
    await user.click(await screen.findByRole('menuitem', { name: /^Purge subscription/ }));
    const dialog = await screen.findByRole('dialog', { name: /^Purge subscription/ });

    expect(await within(dialog).findByText('The system refuses this purge right now')).toBeInTheDocument();
    expect(within(dialog).getAllByText(/The group has 2 members/).length).toBeGreaterThan(0);
    expect(within(dialog).getByRole('button', { name: 'Purge subscription' })).toBeDisabled();
  });
});

describe('the purge and the bulk safety cap', () => {
  it('does not override the cap when the depth is unknown', async () => {
    mockCluster([endpoint('n1', 'primary')]);
    const urls: string[] = [];
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/PHASE3.SRC:purge', ({ request }) => {
        const url = new URL(request.url);
        urls.push(url.search);
        if (url.searchParams.get('dryRun') === 'true') {
          return HttpResponse.json(
            { title: 'The broker did not answer', detail: 'The node timed out after 5s.' },
            { status: 504 },
          );
        }
        return HttpResponse.json({ affectedCount: 4, dryRun: false, node: 'n1' });
      }),
    );
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);

    await user.click(await screen.findByRole('button', { name: 'Actions' }));
    await user.click(await screen.findByRole('menuitem', { name: /^Purge subscription/ }));
    const dialog = await screen.findByRole('dialog', { name: /^Purge subscription/ });
    expect(await within(dialog).findByText(/The node timed out after 5s\./)).toBeInTheDocument();

    await holdButton(within(dialog).getByRole('button', { name: 'Purge subscription' }));

    await vi.waitFor(() => expect(urls).toHaveLength(2));
    // The server's cap is the only guard left when Rahdar cannot state a blast radius.
    expect(urls.at(-1)).not.toContain('override=true');
  });

  it('states the cap it is about to override, and overrides it only then', async () => {
    mockCluster([endpoint('n1', 'primary')]);
    const urls: string[] = [];
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/PHASE3.SRC:purge', ({ request }) => {
        const url = new URL(request.url);
        urls.push(url.search);
        if (url.searchParams.get('dryRun') === 'true') {
          return HttpResponse.json({ affectedCount: 5000, cap: 1000, overCap: true, node: 'n1' });
        }
        return HttpResponse.json({ affectedCount: 5000, dryRun: false, node: 'n1' });
      }),
    );
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);

    await user.click(await screen.findByRole('button', { name: 'Actions' }));
    await user.click(await screen.findByRole('menuitem', { name: /^Purge subscription/ }));
    const dialog = await screen.findByRole('dialog', { name: /^Purge subscription/ });
    expect(await within(dialog).findByText(/over the cap of 1,000/)).toBeInTheDocument();

    await holdButton(within(dialog).getByRole('button', { name: 'Purge anyway, over the cap' }));

    await vi.waitFor(() => expect(urls).toHaveLength(2));
    expect(urls.at(-1)).toContain('override=true');
  });
});

describe('one message, from its row (ADR-0107)', () => {
  it('deletes a single message only once its id is typed, and states the outcome', async () => {
    const summary = {
      position: '205',
      type: 3,
      durable: true,
      priority: 4,
      timestamp: 1789847475826,
      expiration: 0,
      size: 9,
      groupId: null,
      correlationId: null,
      bodyPreview: 'order B-5',
      bodyTruncated: false,
      propertyCount: 0,
      redactions: [],
    };
    const bodies: unknown[] = [];
    mockCluster([endpoint('n1', 'primary')]);
    server.use(
      http.get('*/api/v1/auth/me', () =>
        HttpResponse.json({
          id: 'u1',
          username: 'op',
          mustChangePassword: false,
          grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['*'] }],
        }),
      ),
      http.get('*/api/v1/clusters/c1/resources/artemis.queue/PHASE3.SRC/messages', () =>
        HttpResponse.json({
          data: [summary],
          count: 1,
          countUnavailable: null,
          page: 1,
          pageSize: 200,
          node: 'n1',
        }),
      ),
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/PHASE3.SRC/messages:delete', async ({ request }) => {
        bodies.push(await request.json());
        return HttpResponse.json({ affectedCount: 1 });
      }),
    );
    const user = userEvent.setup();
    renderWithProviders(
      <>
        <Notifications />
        <MessagesView />
      </>,
    );

    await user.click(await screen.findByRole('button', { name: 'Actions for message 205' }));
    const menu = await screen.findByRole('menu', { name: 'Actions for message 205' });
    await user.click(within(menu).getByRole('menuitem', { name: /^Delete…/ }));

    const dialog = await screen.findByRole('dialog', { name: 'Delete message 205' });
    const confirm = within(dialog).getByRole('button', { name: 'Delete this message' });
    await holdButton(confirm);

    // The outcome is announced, politely, and the dialog is out of the way.
    expect(await screen.findByText('Deleted message 205 in subscription "PHASE3.SRC"')).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('dialog', { name: 'Delete message 205' })).not.toBeInTheDocument());
    expect(bodies).toEqual([{ positions: ['205'] }]);
  });

  it('asks for the target subscription on the field when a single message is moved without one', async () => {
    const summary = {
      position: '206',
      type: 3,
      durable: true,
      priority: 4,
      timestamp: 1789847475826,
      expiration: 0,
      size: 9,
      groupId: null,
      correlationId: null,
      bodyPreview: 'order B-6',
      bodyTruncated: false,
      propertyCount: 0,
      redactions: [],
    };
    const posts: unknown[] = [];
    mockCluster([endpoint('n1', 'primary')]);
    server.use(
      http.get('*/api/v1/clusters/c1/resources/artemis.queue/PHASE3.SRC/messages', () =>
        HttpResponse.json({ data: [summary], count: 1, countUnavailable: null, page: 1, pageSize: 200, node: 'n1' }),
      ),
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/PHASE3.SRC/messages:move', async ({ request }) => {
        posts.push(await request.json());
        return HttpResponse.json({ affectedCount: 1 });
      }),
    );
    const user = userEvent.setup();
    renderWithProviders(
      <>
        <Notifications />
        <MessagesView />
      </>,
    );

    await user.click(await screen.findByRole('button', { name: 'Actions for message 206' }));
    const menu = await screen.findByRole('menu', { name: 'Actions for message 206' });
    await user.click(within(menu).getByRole('menuitem', { name: /^Move…/ }));

    const dialog = await screen.findByRole('dialog', { name: 'Move message 206' });
    await user.click(within(dialog).getByRole('button', { name: 'Move message' }));
    const target = within(dialog).getByLabelText('Target subscription');
    expect(target).toBeInvalid();
    expect(within(dialog).getByText('Name the target subscription to move the message.')).toBeInTheDocument();
    expect(target).toHaveFocus();
    expect(posts).toHaveLength(0);

    await user.type(target, 'ARCHIVE');
    await user.click(within(dialog).getByRole('button', { name: 'Move message' }));
    expect(await screen.findByText('Moved message 206 in subscription "PHASE3.SRC"')).toBeInTheDocument();
    expect(posts).toEqual([{ positions: ['206'], target: 'artemis.queue/ARCHIVE' }]);
  });
});

describe('what the open message is read from', () => {
  const PATH = '*/api/v1/clusters/c1/resources/artemis.queue/PHASE3.SRC/messages';
  const row = (position: string, extra: object = {}) => ({
    position,
    type: 3,
    durable: true,
    priority: 4,
    timestamp: 1789847475826,
    expiration: 0,
    size: 40,
    groupId: null,
    correlationId: null,
    bodyPreview: `m-${position}`,
    bodyTruncated: false,
    propertyCount: 1,
    redactions: [],
    ...extra,
  });
  const whole = (position: string) => ({
    ...row(position),
    body: `m-${position}`,
    bodyEncoding: 'TEXT',
    node: 'n1',
    stringProperties: { tenant: 'acme' },
    intProperties: {},
    longProperties: {},
    doubleProperties: {},
    booleanProperties: {},
    withheld: [],
  });
  const pageOf = (data: object[], page: number, count: number, pageSize = 200) => ({
    data,
    count,
    page,
    pageSize,
    hasNext: page * pageSize < count,
    node: 'n1',
  });

  it('is the page it is listed on, so a message past the first page opens with its properties', async () => {
    mockCluster([endpoint('n1', 'primary')]);
    server.use(
      http.get(PATH, ({ request }) => {
        const page = Number(new URL(request.url).searchParams.get('page') ?? 1);
        return HttpResponse.json(pageOf([row(`${page}01`)], page, 250));
      }),
      // As a broker answers that cannot find a message by its id: it is on the page asked for, or nowhere.
      http.get(`${PATH}/:position`, ({ request, params }) => {
        const asked = new URL(request.url).searchParams;
        return asked.get('page') === String(params.position)[0] && asked.get('size') === '200'
          ? HttpResponse.json(whole(String(params.position)))
          : HttpResponse.json({ title: 'Not found', detail: 'There is no such message.' }, { status: 404 });
      }),
    );
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);
    const pane = within(await screen.findByRole('region', { name: 'The open record' }));
    expect(await pane.findByText('acme')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Next' }));
    const next = within(screen.getByRole('region', { name: 'The open record' }));
    expect(await next.findByRole('heading', { name: '201' })).toBeInTheDocument();
    expect(await next.findByText('acme')).toBeInTheDocument();
    expect(screen.queryByText('There is no such message.')).not.toBeInTheDocument();

    await user.click(next.getByRole('button', { name: 'Details' }));
    expect(await within(await screen.findByRole('dialog')).findByText('acme')).toBeInTheDocument();
  });

  it('says that a listed message moved or was consumed, and not that it does not exist', async () => {
    mockCluster([endpoint('n1', 'primary')]);
    server.use(
      http.get(PATH, () => HttpResponse.json(pageOf([row('1')], 1, 1))),
      http.get(`${PATH}/:position`, () =>
        HttpResponse.json({ title: 'Not found', detail: 'There is no such message.' }, { status: 404 }),
      ),
    );
    renderWithProviders(<MessagesView />);
    const pane = within(await screen.findByRole('region', { name: 'The open record' }));
    expect(await pane.findByText(/it was consumed, or it moved to an earlier page/)).toBeInTheDocument();
    expect(screen.queryByText('There is no such message.')).not.toBeInTheDocument();
  });

  it('stays the same message while its menu is open, though it is consumed meanwhile', async () => {
    let consumed = false;
    mockCluster([endpoint('n1', 'primary')]);
    server.use(
      http.get(PATH, () => HttpResponse.json(pageOf(consumed ? [row('2')] : [row('1'), row('2')], 1, 2))),
      http.get(`${PATH}/:position`, ({ params }) => HttpResponse.json(whole(String(params.position)))),
    );
    const user = userEvent.setup();
    const { client } = renderWithProviders(<MessagesView />);
    const pane = () => within(screen.getByRole('region', { name: 'The open record' }));
    await screen.findByRole('region', { name: 'The open record' });
    await user.click(pane().getByRole('button', { name: 'Actions for 1' }));
    const menu = await screen.findByRole('menu', { name: 'Actions for 1' });

    consumed = true;
    await act(() => client.invalidateQueries());
    await waitFor(() => expect(screen.queryByRole('rowheader', { name: /^1$/ })).not.toBeInTheDocument());
    expect(pane().getByRole('heading', { name: '1' })).toBeInTheDocument();

    await user.click(within(menu).getByRole('menuitem', { name: /^Delete…/ }));
    expect(await screen.findByRole('dialog', { name: 'Delete message 1' })).toBeInTheDocument();
    // The menu has closed: the pane goes on with what the page holds.
    expect(await screen.findByRole('heading', { name: '2', hidden: true })).toBeInTheDocument();
  });

  it('is not the whole of a very large message, whose properties are said to be under Details', async () => {
    const asked: string[] = [];
    mockCluster([endpoint('n1', 'primary')]);
    server.use(
      http.get(PATH, () =>
        HttpResponse.json(pageOf([row('1', { size: 70_000, propertyCount: 7, bodyTruncated: true })], 1, 1)),
      ),
      http.get(`${PATH}/:position`, ({ params }) => {
        asked.push(String(params.position));
        return HttpResponse.json(whole('1'));
      }),
    );
    renderWithProviders(<MessagesView />);
    const pane = within(await screen.findByRole('region', { name: 'The open record' }));
    expect(pane.getByRole('heading', { name: 'Properties' })).toBeInTheDocument();
    expect(pane.getByText(/^7 properties, not read .* Details shows them\.$/)).toBeInTheDocument();
    expect(asked).toEqual([]);
  });

  it('says that a later page was drained, and not that the subscription is empty, and leads back to the first', async () => {
    searchState = { page: 3 };
    mockCluster([endpoint('n1', 'primary')]);
    server.use(
      http.get(PATH, ({ request }) => {
        const page = Number(new URL(request.url).searchParams.get('page') ?? 1);
        return HttpResponse.json(pageOf(page === 3 ? [] : [row('1')], page, 250));
      }),
      http.get(`${PATH}/:position`, () => HttpResponse.json(whole('1'))),
    );
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);
    expect(await screen.findByText('Nothing on this page any more')).toBeInTheDocument();
    expect(screen.getByText(/250 are left, on earlier pages/)).toBeInTheDocument();
    expect(screen.getByText('page 3, past the last of 2')).toBeInTheDocument();
    expect(screen.queryByText('This subscription has no messages')).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Go to the first page' }));
    expect(await screen.findByText('page 1 of 2')).toBeInTheDocument();
  });

  it('is named by a copied link with the page and the filter it is listed under', async () => {
    searchState = { page: 2, filter: "region = 'eu'" };
    mockCluster([endpoint('n1', 'primary')]);
    server.use(
      http.get(PATH, () => HttpResponse.json(pageOf([row('201')], 2, 250))),
      http.get(`${PATH}/:position`, () => HttpResponse.json(whole('201'))),
    );
    const user = userEvent.setup();
    const copied = vi.spyOn(navigator.clipboard, 'writeText').mockResolvedValue();
    renderWithProviders(<MessagesView />);
    await user.click(await screen.findByRole('button', { name: 'Actions for message 201' }));
    await user.click(await screen.findByRole('menuitem', { name: 'Copy link to this message' }));
    const link = new URL(copied.mock.lastCall![0]).searchParams;
    expect(Object.fromEntries(link)).toMatchObject({ page: '2', filter: "region = 'eu'" });
    copied.mockRestore();
  });
});
