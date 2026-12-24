import { ARTEMIS_KINDS, destinationIdentity, subscriptionIdentity } from '../../test/wire.ts';
import { ledger } from '../../test/features.ts';
import { useSyncExternalStore } from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';

// The address, as the router keeps it: what the view writes is what it reads next.
const address = {
  search: {} as Record<string, unknown>,
  heard: new Set<() => void>(),
  go(next: { search: (prev: Record<string, unknown>) => Record<string, unknown> }) {
    address.search = next.search(address.search);
    address.heard.forEach((hear) => hear());
  },
  hear(listener: () => void) {
    address.heard.add(listener);
    return () => address.heard.delete(listener);
  },
};
vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useParams: () => ({ clusterId: 'c1' }),
  useNavigate: () => address.go,
  useSearch: () => useSyncExternalStore(address.hear, () => address.search),
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));

const { DeadLettersView } = await import('./DeadLettersView.tsx');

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
    http.get('*/api/v1/clusters/c1', () =>
      HttpResponse.json({
        id: 'c1',
        name: 'prod',
        description: null,
        topology: { clusterId: 'c1', nodes: [] },
        kinds: ARTEMIS_KINDS,
        features: ledger(),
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
}

function dlq(body: Record<string, unknown>) {
  server.use(http.get('*/api/v1/clusters/c1/dead-letters', () => HttpResponse.json(body)));
}

const QUEUE = {
  ...subscriptionIdentity('DLQ.orders', 'DLQ'),
  totalDepth: 7,
  unknownDepthNodes: 0,
  perNode: [
    { nodeId: 'n1', nodeName: 'primary', depth: 4 },
    { nodeId: 'n2', nodeName: 'backup', depth: 3 },
  ],
};

describe('DeadLettersView', () => {
  beforeEach(() => {
    address.search = {};
  });

  it('is one page named Dead letters, listing each subscription with its depth as a link to its messages', async () => {
    signedInWith(['*']);
    dlq({
      settingsAvailable: true,
      destinations: [{ ...destinationIdentity('DLQ'), purpose: 'dead-letter', subscriptions: [QUEUE] }],
    });
    renderWithProviders(<DeadLettersView />);

    expect(await screen.findByRole('heading', { level: 1, name: 'Dead letters' })).toBeInTheDocument();
    expect(screen.getAllByRole('heading', { level: 1 })).toHaveLength(1);
    const grid = await screen.findByRole('grid', { name: 'Dead-letter subscriptions' });
    expect(await within(grid).findByRole('link', { name: 'DLQ.orders' })).toHaveAttribute(
      'href',
      '/clusters/c1/subscriptions/DLQ.orders/messages',
    );
    expect(within(grid).getByRole('gridcell', { name: '7' })).toBeInTheDocument();
  });

  it('opens the per-node depth as terms and values from the row menu', async () => {
    signedInWith(['*']);
    dlq({
      settingsAvailable: true,
      destinations: [{ ...destinationIdentity('DLQ'), purpose: 'dead-letter', subscriptions: [QUEUE] }],
    });
    const user = userEvent.setup();
    renderWithProviders(<DeadLettersView />);

    await user.click(await screen.findByRole('button', { name: /^Actions for dead-letter subscription DLQ.orders/ }));
    await user.click(await screen.findByRole('menuitem', { name: 'Per-node breakdown' }));

    const pane = await screen.findByRole('region', { name: 'The open subscription' });
    const list = within(pane).getByRole('group', { name: 'Messages on each node' });
    expect(within(list).getByText('primary')).toBeInTheDocument();
    expect(within(list).getByText('4 messages')).toBeInTheDocument();
    expect(within(list).getByText('3 messages')).toBeInTheDocument();
  });

  it('says a depth no node reported is unknown, and a partial total names the nodes it leaves out', async () => {
    signedInWith(['*']);
    dlq({
      settingsAvailable: true,
      destinations: [
        {
          ...destinationIdentity('DLQ'),
          purpose: 'dead-letter',
          subscriptions: [
            {
              ...QUEUE,
              totalDepth: null,
              unknownDepthNodes: 2,
              perNode: [
                { nodeId: 'n1', nodeName: 'primary', depth: null },
                { nodeId: 'n2', nodeName: 'backup', depth: null },
              ],
            },
            {
              ...QUEUE,
              name: 'Expiry.orders',
              totalDepth: 4,
              unknownDepthNodes: 1,
              perNode: [
                { nodeId: 'n1', nodeName: 'primary', depth: 4 },
                { nodeId: 'n2', nodeName: 'backup', depth: null },
              ],
            },
          ],
        },
      ],
    });
    const user = userEvent.setup();
    renderWithProviders(<DeadLettersView />);

    const grid = await screen.findByRole('grid', { name: 'Dead-letter subscriptions' });
    expect(await within(grid).findByRole('gridcell', { name: 'Unknown' })).toBeInTheDocument();
    expect(within(grid).getByRole('gridcell', { name: '4 (1 node unknown)' })).toBeInTheDocument();

    await user.click(await screen.findByRole('button', { name: /^Actions for dead-letter subscription DLQ.orders/ }));
    await user.click(await screen.findByRole('menuitem', { name: 'Per-node breakdown' }));
    const pane = await screen.findByRole('region', { name: 'The open subscription' });
    // Its total, and each of its two nodes.
    expect(within(pane).getAllByText('Unknown')).toHaveLength(3);
  });

  it('reads one subscription after another from the keyboard, keeping the open one in the address', async () => {
    signedInWith(['*']);
    dlq({
      settingsAvailable: true,
      destinations: [
        {
          ...destinationIdentity('DLQ'),
          purpose: 'dead-letter',
          subscriptions: [QUEUE, { ...QUEUE, ...subscriptionIdentity('DLQ.refunds', 'DLQ') }],
        },
      ],
    });
    const user = userEvent.setup();
    renderWithProviders(<DeadLettersView />);

    (await screen.findByRole('rowheader', { name: 'DLQ.orders' })).focus();
    await user.keyboard(' ');
    expect(address.search).toEqual({ open: 'DLQ/DLQ.orders' });
    await user.keyboard('{ArrowDown}');
    await waitFor(() => expect(address.search).toEqual({ open: 'DLQ/DLQ.refunds' }));
    const pane = screen.getByRole('region', { name: 'The open subscription' });
    expect(within(pane).getByRole('heading', { level: 2, name: 'DLQ.refunds' })).toBeInTheDocument();
    expect(within(pane).getByRole('link', { name: 'Browse messages' })).toHaveAttribute(
      'href',
      '/clusters/c1/subscriptions/DLQ.refunds/messages',
    );

    await user.keyboard('{Escape}');
    expect(address.search).toEqual({ open: undefined });
    expect(screen.getByRole('grid', { name: 'Dead-letter subscriptions' })).toContainElement(
      document.activeElement as HTMLElement,
    );
  });

  it('says that a subscription a link names is not in the list now', async () => {
    address.search = { open: 'DLQ/DLQ.gone' };
    signedInWith(['*']);
    dlq({
      settingsAvailable: true,
      destinations: [{ ...destinationIdentity('DLQ'), purpose: 'dead-letter', subscriptions: [QUEUE] }],
    });
    renderWithProviders(<DeadLettersView />);
    expect(await screen.findByText('Not in this list now')).toBeInTheDocument();
  });

  it('offers Replay all through the shared preview, and explains why not to an operator who may not move messages', async () => {
    signedInWith(['message:read']);
    dlq({
      settingsAvailable: true,
      destinations: [{ ...destinationIdentity('DLQ'), purpose: 'dead-letter', subscriptions: [QUEUE] }],
    });
    const user = userEvent.setup();
    renderWithProviders(<DeadLettersView />);

    await user.click(await screen.findByRole('button', { name: /^Actions for dead-letter subscription DLQ.orders/ }));
    const item = await screen.findByRole('menuitem', { name: /^Replay all…/ });
    await waitFor(() => expect(item).toHaveAttribute('aria-disabled', 'true'));
    await user.click(item);

    expect(
      await screen.findByRole('dialog', { name: 'Why replaying this subscription is unavailable' }),
    ).toHaveTextContent('Move or retry messages');
  });

  it('previews a replay of the subscription chosen from its row', async () => {
    signedInWith(['*']);
    dlq({
      settingsAvailable: true,
      destinations: [{ ...destinationIdentity('DLQ'), purpose: 'dead-letter', subscriptions: [QUEUE] }],
    });
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/DLQ.orders/messages:retry', () =>
        HttpResponse.json({ affectedCount: 7, cap: 100, overCap: false, node: 'n1' }),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(<DeadLettersView />);

    await user.click(await screen.findByRole('button', { name: /^Actions for dead-letter subscription DLQ.orders/ }));
    await user.click(await screen.findByRole('menuitem', { name: /^Replay all…/ }));
    await user.click(await screen.findByRole('button', { name: 'Preview' }));

    expect(await screen.findByRole('button', { name: 'Retry 7 messages' })).toBeEnabled();
  });

  it('says the dead-letter settings could not be read, and infers no subscription from its name', async () => {
    signedInWith(['*']);
    dlq({ settingsAvailable: false, destinations: [] });
    renderWithProviders(<DeadLettersView />);

    expect(await screen.findByText('Dead-letter configuration unavailable')).toBeInTheDocument();
    expect(
      screen.getByText(/destination settings could not be read\. Grant the connection management-read access/),
    ).toBeInTheDocument();
  });

  it('teaches what is empty when nothing is dead-lettered, naming the dead-letter destination', async () => {
    signedInWith(['*']);
    dlq({
      settingsAvailable: true,
      destinations: [{ ...destinationIdentity('DLQ'), purpose: 'dead-letter', subscriptions: [] }],
    });
    renderWithProviders(<DeadLettersView />);

    expect(await screen.findByText('No dead-lettered messages')).toBeInTheDocument();
    expect(screen.getByText('DLQ')).toBeInTheDocument();
  });

  it('states why the subscriptions could not be read, with a retry, in place of the rows', async () => {
    signedInWith(['*']);
    server.use(
      http.get('*/api/v1/clusters/c1/dead-letters', () =>
        HttpResponse.json({ title: 'Cluster unreachable', detail: 'No node answered.' }, { status: 502 }),
      ),
    );
    renderWithProviders(<DeadLettersView />);

    const alert = await screen.findByRole('alert');
    expect(within(alert).getByText('Rahdar failed to complete the request')).toBeInTheDocument();
    expect(within(alert).getByRole('button', { name: 'Retry' })).toBeInTheDocument();
  });

  it('says which node hides its queues, and never that nothing is dead-lettered', async () => {
    signedInWith(['*']);
    const gap = {
      certain: true,
      reason: 'broker-1 does not let this account list its queues',
      grant: "Access to listQueues for the account's role",
      snippet: '<access method="listQueues"/>',
    };
    dlq({ settingsAvailable: true, destinations: [], gaps: [gap] });
    renderWithProviders(<DeadLettersView />);

    expect(await screen.findByText('No dead-lettered messages where Rahdar could look')).toBeInTheDocument();
    expect(screen.getByText(gap.reason)).toBeInTheDocument();
  });
});
