import {
  ARTEMIS_KINDS,
  ARTEMIS_SYSTEM,
  destinationIdentity,
  KAFKA_KINDS,
  KAFKA_SYSTEM,
  RABBITMQ_KINDS,
  RABBITMQ_SYSTEM,
} from '../../test/wire.ts';
import { ledger } from '../../test/features.ts';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { delay, http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';

let search: Record<string, unknown> = {};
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

const { ResourceView } = await import('./ResourceView.tsx');

beforeEach(() => {
  search = {};
  navigate.mockReset();
});

function consumer(id: string) {
  return {
    nodeId: 'n1',
    nodeName: 'node-a',
    id: `artemis.consumer/s1/${id}`,
    kind: 'artemis.consumer',
    kindLabel: { singular: 'Consumer', plural: 'Consumers' },
    channel: 'artemis.session/s1',
    subscription: 'artemis.queue/orders',
    destination: 'artemis.address/orders',
    protocol: 'CORE',
    messagesDelivered: 7,
    messagesAcknowledged: 5,
    messagesInFlight: 0,
  };
}

function serve({
  consumers = [],
  nodes = [],
  permissions = ['*'],
  system,
  kinds,
  states = {},
}: {
  consumers?: object[];
  nodes?: object[];
  permissions?: string[];
  system?: object;
  kinds?: object[];
  states?: Record<string, 'UNAVAILABLE' | 'REFUSED'>;
} = {}) {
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
        name: 'c1',
        system,
        kinds,
        topology: { nodes },
        features: ledger(
          states,
          {},
          ((system as { id?: string } | undefined)?.id ?? 'artemis') as 'artemis' | 'kafka' | 'rabbitmq',
        ),
      }),
    ),
    http.get('*/api/v1/clusters/c1/destinations', () =>
      HttpResponse.json({ data: [], count: 0, page: 1, pageSize: 200, hasNext: false }),
    ),
    http.get('*/api/v1/clusters/c1/consumers', () =>
      HttpResponse.json({ data: consumers, count: consumers.length, page: 1, pageSize: 200, hasNext: false }),
    ),
  );
}

/** What the last navigate() call does to the destination it starts from. */
function nextSearch(prev: Record<string, unknown> = {}) {
  const call = navigate.mock.lastCall![0] as { search: (p: Record<string, unknown>) => Record<string, unknown> };
  return call.search(prev);
}

describe('ResourceView', () => {
  it('lists each row with the node it came from and the action it implies', async () => {
    serve({ consumers: [consumer('c-1')] });
    renderWithProviders(<ResourceView kind="consumers" />);

    const grid = await screen.findByRole('grid', { name: 'Consumers' });
    expect(await within(grid).findByText('node-a')).toBeInTheDocument();
    expect(within(grid).getByRole('columnheader', { name: 'Node' })).toBeInTheDocument();
    expect(
      within(grid).getByRole('button', { name: "Close the consumer's connection for orders" }),
    ).toBeInTheDocument();
    expect(await screen.findByText('1–1 of 1 consumers')).toBeInTheDocument();
  });

  it('puts the sort in the destination and starts again at the first page', async () => {
    serve({ consumers: [consumer('c-1')] });
    const user = userEvent.setup();
    renderWithProviders(<ResourceView kind="consumers" />);

    await screen.findByText('node-a');
    await user.click(within(screen.getByRole('columnheader', { name: /Subscription/ })).getByRole('button'));

    expect(nextSearch({ page: 3, q: 'x' })).toEqual({ page: undefined, q: 'x', sort: 'subscription' });
  });

  it('teaches what a consumer is when there is none', async () => {
    serve();
    renderWithProviders(<ResourceView kind="consumers" />);

    expect(await screen.findByText('No consumers right now')).toBeInTheDocument();
    expect(screen.getByText(/listed while their client is attached to a subscription/)).toBeInTheDocument();
    expect(screen.getByText(/Read live from every serving node/)).toBeInTheDocument();
  });

  it('says the filter emptied it, and clears the filter from the destination', async () => {
    search = { q: 'zzz' };
    serve();
    const user = userEvent.setup();
    renderWithProviders(<ResourceView kind="consumers" />);

    expect(await screen.findByText('No consumer matches "zzz"')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Clear filters' }));

    expect(nextSearch({ q: 'zzz', page: 2 })).toEqual({ q: undefined, page: undefined });
    expect(screen.getByRole('textbox', { name: 'Filter consumers' })).toHaveValue('');
  });

  it('names the nodes that did not answer instead of presenting an empty view', async () => {
    serve({ nodes: [{ endpoints: [{ name: 'node-a', lastError: 'refused' }, { name: 'node-b' }] }] });
    renderWithProviders(<ResourceView kind="consumers" />);

    expect(await screen.findByText('node-a could not be reached')).toBeInTheDocument();
    expect(screen.queryByText('No consumers right now')).not.toBeInTheDocument();
  });

  const silent = { certain: true, reason: 'node-b did not answer. Its consumers are missing.' };
  const serveShort = () => {
    serve();
    server.use(
      http.get('*/api/v1/clusters/c1/consumers', () =>
        HttpResponse.json({ data: [], count: 0, page: 1, pageSize: 200, hasNext: false, gaps: [silent] }),
      ),
    );
  };

  it('names the node that did not answer, and does not say there are none', async () => {
    serveShort();
    renderWithProviders(<ResourceView kind="consumers" />);

    expect(await screen.findByText('No consumers where Rahdar could look')).toBeInTheDocument();
    expect(screen.getByText(silent.reason)).toBeInTheDocument();
    expect(screen.queryByText('No consumers right now')).not.toBeInTheDocument();
  });

  it('keeps the reason above a filtered list', async () => {
    search = { q: 'zzz' };
    serveShort();
    renderWithProviders(<ResourceView kind="consumers" />);

    const empty = await screen.findByRole('region', { name: 'No consumer matches "zzz"' });
    expect(empty).toHaveTextContent('There may be others.');
    expect(within(empty).getByRole('button', { name: 'Clear filters' })).toBeInTheDocument();
    expect(screen.getByText(silent.reason)).toBeInTheDocument();
  });

  it('states why the rows could not be listed, and offers to retry', async () => {
    server.use(
      http.get('*/api/v1/clusters/c1/consumers', () =>
        HttpResponse.json({ title: 'Listing failed', detail: 'No node answered.' }, { status: 502 }),
      ),
    );
    renderWithProviders(<ResourceView kind="consumers" />);

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Rahdar failed to complete the request');
    expect(within(alert).getByRole('button', { name: 'Retry' })).toBeInTheDocument();
  });
});

describe('ResourceView destinations of teams', () => {
  function destination(name: string, ownerTeam?: { id: string; name: string }) {
    return {
      nodeId: 'n1',
      nodeName: 'node-a',
      ...destinationIdentity(name),
      delivery: ['POINT_TO_POINT'],
      subscriptionCount: 1,
      messageCount: 3,
      allowedActions: ['destination:read'],
      ...(ownerTeam ? { ownerTeam } : {}),
    };
  }

  function serveDestinations(rows: object[], access: { permissions: string[]; anywhere: string[] }) {
    serve();
    server.use(
      http.get('*/api/v1/clusters/c1/destinations', () =>
        HttpResponse.json({ data: rows, count: rows.length, page: 1, pageSize: 200, hasNext: false }),
      ),
      http.get('*/api/v1/me/access', ({ request }) => {
        const clusterId = new URL(request.url).searchParams.get('clusterId');
        return HttpResponse.json({
          ...access,
          canSeeCluster: clusterId ? true : null,
          teams: [],
          createPatterns: { subscription: [], destination: [] },
        });
      }),
    );
  }

  it('shows the team that owns each destination, and says when none does', async () => {
    serveDestinations([destination('orders.in', { id: 't1', name: 'Orders' }), destination('legacy.in')], {
      permissions: ['destination:read', 'user:admin'],
      anywhere: [],
    });
    renderWithProviders(<ResourceView kind="destinations" />);

    const grid = await screen.findByRole('grid', { name: 'Destinations' });
    expect(await within(grid).findByRole('link', { name: 'Owner: team Orders' })).toBeInTheDocument();
    expect(within(grid).getByText('No owner')).toBeInTheDocument();
  });

  it("says there are no destinations in the caller's teams when they reach destinations only through a team", async () => {
    serveDestinations([], { permissions: [], anywhere: ['destination:read'] });
    renderWithProviders(<ResourceView kind="destinations" />);

    expect(await screen.findByText('No destinations in your teams on this cluster')).toBeInTheDocument();
  });

  it('says the caller is in no team on the cluster, and whom to ask, when they reach nothing', async () => {
    serveDestinations([], { permissions: [], anywhere: [] });
    renderWithProviders(<ResourceView kind="destinations" />);

    expect(await screen.findByText("You're not in any team on this cluster")).toBeInTheDocument();
    expect(screen.getByText(/Ask a platform administrator to add you to a team/)).toBeInTheDocument();
  });
});

describe('ResourceView page structure', () => {
  it.each([
    ['destinations', 'Destinations'],
    ['consumers', 'Consumers'],
    ['channels', 'Channels'],
    ['connections', 'Connections'],
    ['producers', 'Producers'],
  ] as const)('is one page whose single h1 names the %s', async (kind, title) => {
    serve();
    renderWithProviders(<ResourceView kind={kind} />);

    expect(await screen.findByRole('heading', { level: 1, name: title })).toBeInTheDocument();
    expect(screen.getAllByRole('heading', { level: 1 })).toHaveLength(1);
  });

  it('does not say there are no consumers while the first page is still loading', async () => {
    serve();
    server.use(http.get('*/api/v1/clusters/c1/consumers', async () => delay('infinite')));
    renderWithProviders(<ResourceView kind="consumers" />);

    await screen.findByRole('grid', { name: 'Consumers' });
    expect(screen.queryByText(/^No consumers$/)).not.toBeInTheDocument();
    expect(screen.queryByText('No consumers right now')).not.toBeInTheDocument();
  });

  it('leaves out the action column where no destination can have its consumers closed', async () => {
    serve({ system: KAFKA_SYSTEM, kinds: KAFKA_KINDS });
    renderWithProviders(<ResourceView kind="destinations" />);

    const grid = await screen.findByRole('grid');
    await waitFor(() => expect(within(grid).getByRole('columnheader', { name: 'Node' })).toBeInTheDocument());
    expect(within(grid).queryByRole('columnheader', { name: 'Action' })).not.toBeInTheDocument();
  });

  describe('the New destination action', () => {
    it("opens the cluster system's own form when it contributes one", async () => {
      serve({ system: RABBITMQ_SYSTEM, kinds: RABBITMQ_KINDS });
      const user = userEvent.setup();
      renderWithProviders(<ResourceView kind="destinations" />);

      await waitFor(() => expect(screen.getByRole('button', { name: 'New destination' })).toBeEnabled());
      await user.click(screen.getByRole('button', { name: 'New destination' }));

      expect(await screen.findByRole('dialog')).toBeInTheDocument();
    });

    it('is disabled with the reason when the system has no destination it can create', async () => {
      const kinds = KAFKA_KINDS.map((k) => (k.resourceClass === 'DESTINATION' ? { ...k, verbs: [] } : k));
      serve({ system: KAFKA_SYSTEM, kinds });
      const user = userEvent.setup();
      renderWithProviders(<ResourceView kind="destinations" />);

      expect(await screen.findByRole('button', { name: 'New topic' })).toBeDisabled();
      await user.click(screen.getByRole('button', { name: 'Why creating a topic is unavailable' }));
      expect(await screen.findByText(/Apache Kafka topics cannot be created/)).toBeInTheDocument();
    });

    it('is disabled when the caller may not create destinations', async () => {
      serve({ system: RABBITMQ_SYSTEM, kinds: RABBITMQ_KINDS, permissions: ['destination:read'] });
      renderWithProviders(<ResourceView kind="destinations" />);

      await waitFor(() => expect(screen.getByRole('button', { name: 'New destination' })).toBeDisabled());
    });

    it('points a Classic cluster at where its queues are listed', async () => {
      const kind = (id: string, resourceClass: string, singular: string, plural: string) => ({
        id,
        resourceClass,
        partitioned: false,
        label: { singular, plural },
        verbs: ['create'],
      });
      serve({
        system: { id: 'activemq', name: 'Apache ActiveMQ Classic' },
        kinds: [
          kind('activemq.topic', 'DESTINATION', 'Topic', 'Topics'),
          kind('activemq.queue', 'SUBSCRIPTION', 'Queue', 'Queues'),
          kind('activemq.durable', 'SUBSCRIPTION', 'Durable subscription', 'Durable subscriptions'),
        ],
        nodes: [{ endpoints: [] }, { endpoints: [] }],
      });
      renderWithProviders(<ResourceView kind="destinations" />);

      const link = await screen.findByRole('link', { name: 'Subscriptions' });
      expect(link).toHaveAttribute('href', expect.stringContaining('/clusters/c1/subscriptions'));
      expect(link.parentElement).toHaveTextContent(
        'Topics, read live, one row for each broker that holds one. Queues and Durable subscriptions are under Subscriptions.',
      );
    });

    it('names the destination kind in the reason when the caller may not create one', async () => {
      serve({ system: ARTEMIS_SYSTEM, kinds: ARTEMIS_KINDS, permissions: ['destination:read'] });
      const user = userEvent.setup();
      renderWithProviders(<ResourceView kind="destinations" />);

      await waitFor(() => expect(screen.getByRole('button', { name: 'New destination' })).toBeDisabled());
      await user.click(screen.getByRole('button', { name: 'Why creating a destination is unavailable' }));
      expect(
        await screen.findByText('Creating a destination needs the destination:create permission.'),
      ).toBeInTheDocument();
    });

    it('stays, disabled, when the broker refuses the account to manage destinations', async () => {
      serve({ system: ARTEMIS_SYSTEM, kinds: ARTEMIS_KINDS, states: { 'destinations.manage': 'REFUSED' } });
      renderWithProviders(<ResourceView kind="destinations" />);

      await waitFor(() => expect(screen.getByRole('button', { name: 'New destination' })).toBeDisabled());
      expect(screen.getByRole('button', { name: 'Why creating a destination is unavailable' })).toBeEnabled();
    });

    it('is not offered when the cluster cannot manage destinations', async () => {
      serve({
        system: ARTEMIS_SYSTEM,
        kinds: ARTEMIS_KINDS,
        states: { 'destinations.manage': 'UNAVAILABLE' },
      });
      renderWithProviders(<ResourceView kind="destinations" />);

      await screen.findByRole('heading', { level: 1, name: 'Destinations' });
      await waitFor(() => expect(screen.queryByRole('button', { name: 'New destination' })).not.toBeInTheDocument());
    });

    it('opens the Kafka topic form, and is not offered on the other views', async () => {
      serve({ system: KAFKA_SYSTEM, kinds: KAFKA_KINDS });
      const user = userEvent.setup();
      const { unmount } = renderWithProviders(<ResourceView kind="destinations" />);
      expect(await screen.findByRole('heading', { level: 1, name: 'Destinations' })).toBeInTheDocument();
      expect(await screen.findByText(/A topic is a destination on this cluster/)).toBeInTheDocument();
      expect(screen.queryByText(/Read live from every serving node/)).not.toBeInTheDocument();
      await waitFor(() => expect(screen.getByRole('button', { name: 'New topic' })).toBeEnabled());
      expect(screen.queryByRole('button', { name: 'New destination' })).not.toBeInTheDocument();
      await user.click(screen.getByRole('button', { name: 'New topic' }));
      expect(await screen.findByRole('dialog', { name: 'Create topic' })).toBeInTheDocument();
      unmount();

      serve({ system: RABBITMQ_SYSTEM, kinds: RABBITMQ_KINDS });
      renderWithProviders(<ResourceView kind="consumers" />);
      await screen.findByText('No consumers right now');
      expect(screen.queryByRole('button', { name: 'New destination' })).not.toBeInTheDocument();
    });
  });
});
