import { IconList } from '@tabler/icons-react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { delay, http, HttpResponse } from 'msw';
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { IconSitemap } from '@tabler/icons-react';
import { createRoute } from '@tanstack/react-router';

import { CONTRACT, defineFeature } from '../../kernel/feature.ts';
import { clusterRoute } from '../../kernel/routing/roots.ts';
import { clustersFeature } from './feature.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { paged } from '../../kernel/api/paging.ts';
import type { ClusterSummary, EnvironmentView } from './api.ts';

const option = (name: RegExp | string) => screen.findByRole('option', { name });

const ENVIRONMENTS: EnvironmentView[] = [
  { id: 'e-prod', name: 'Production', colour: '#b3541e', sortOrder: 1 },
  { id: 'e-stage', name: 'Staging', colour: '#2f6f8f', sortOrder: 2 },
];

function cluster(id: string, name: string, over: Partial<ClusterSummary> = {}): ClusterSummary {
  return {
    id,
    name,
    health: 'OK',
    reachability: 'REACHABLE',
    nodeCount: 2,
    updatedAt: '2026-01-01T00:00:00Z',
    environmentId: null,
    system: { id: 'artemis', name: 'Apache ActiveMQ Artemis' },
    kinds: [],
    ...over,
    features: over.features ?? {},
  };
}

/** A cheap view of a cluster, at the path of the real Subscriptions view, so what is under test is the switcher and not a screen. */
const QUEUES = defineFeature({
  contract: CONTRACT,
  id: 'resources',
  routes: {
    cluster: [
      createRoute({
        getParentRoute: () => clusterRoute,
        path: 'subscriptions',
        component: () => <p>A cluster's subscriptions</p>,
      }),
    ],
  },
});

/** A view for one system only, as the Artemis configuration is. */
const ARTEMIS_ONLY = defineFeature({
  contract: CONTRACT,
  id: 'brokerconfig',
  routes: {
    cluster: [
      createRoute({
        getParentRoute: () => clusterRoute,
        path: 'artemis/configuration',
        component: () => <p>An Artemis cluster's configuration</p>,
      }),
    ],
  },
  nav: [
    {
      group: 'observe',
      order: 10,
      label: 'Configuration',
      icon: IconSitemap,
      path: 'artemis/configuration',
      system: 'artemis',
    },
  ],
});

const SMALL = [
  cluster('c1', 'prod-emea', { environmentId: 'e-prod', health: 'DEGRADED' }),
  cluster('c2', 'prod-apac', { environmentId: 'e-prod', nodeCount: 1 }),
  cluster('c3', 'stage-eu', { environmentId: 'e-stage' }),
  cluster('c4', 'scratch'),
];

/** The cluster's own read, agreeing with its summary unless a test says otherwise. */
function detailOf(summary: ClusterSummary, health: Record<string, unknown> = {}) {
  return {
    id: summary.id,
    name: summary.name,
    description: null,
    system: summary.system,
    kinds: [],
    topology: { clusterId: summary.id, nodes: [] },
    features: { revision: 1, stale: false, pending: false, redacted: false, entries: [] },
    health: {
      clusterId: summary.id,
      level: summary.health,
      liveEndpointNames: [],
      splitBrain: 'NONE',
      replicationBehind: false,
      notes: [],
      credentialRejections: [],
      ...health,
    },
  };
}

function mockApi(clusters: ClusterSummary[] = SMALL, { latency = 0 }: { latency?: number } = {}) {
  server.use(
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'operator',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['*'] }],
      }),
    ),
    http.get('*/api/v1/clusters', async () => {
      await delay(latency);
      return HttpResponse.json(paged(clusters));
    }),
    http.get('*/api/v1/environments', () => HttpResponse.json(paged(ENVIRONMENTS))),
    http.get('*/api/v1/alerts/firing/counts', () => HttpResponse.json(paged([]))),
    // The open cluster's own read, which the trigger's health follows.
    http.get('*/api/v1/clusters/:id', ({ params }) => {
      const summary = clusters.find((c) => c.id === params.id);
      return summary
        ? HttpResponse.json(detailOf(summary))
        : HttpResponse.json({ status: 404, title: 'Not found', detail: 'No such cluster' }, { status: 404 });
    }),
    // Whatever a view of the open cluster asks for: the switcher is what is under test, not the view.
    http.all('*/api/v1/clusters/*', () =>
      HttpResponse.json({ status: 404, title: 'Not found', detail: 'Not stubbed' }, { status: 404 }),
    ),
  );
}

describe('ClusterSwitcher', () => {
  beforeEach(() => window.localStorage.clear());
  afterEach(() => vi.restoreAllMocks());

  it('says "All clusters" on an estate page, in the same row it shows a cluster in', async () => {
    mockApi();
    renderAppAt('/inbox');

    const trigger = await screen.findByRole('button', { name: /All clusters/ });
    expect(trigger).toHaveTextContent('All clusters');
    expect(trigger).toHaveAttribute('aria-expanded', 'false');
  });

  it('opens a cluster from the estate where the operator last left it', async () => {
    mockApi();
    localStorage.setItem(
      'as:last-place',
      JSON.stringify({
        clusterId: 'c1',
        clusterName: 'prod-emea',
        label: 'Subscriptions',
        to: '/clusters/c1/subscriptions',
        search: { q: 'orders' },
      }),
    );
    const user = userEvent.setup();
    const { router } = renderAppAt('/inbox', [QUEUES]);

    await user.click(await screen.findByRole('button', { name: /All clusters/ }));
    await user.click(await screen.findByRole('option', { name: /prod-emea/ }));

    await waitFor(() => expect(router.state.location.pathname).toBe('/clusters/c1/subscriptions'));
    expect(router.state.location.search).toEqual({ q: 'orders' });
  });

  it('shows the open cluster with its environment and what is wrong in words, and names its node count', async () => {
    mockApi();
    renderAppAt('/clusters/c1/subscriptions', [QUEUES]);

    // The clusters and the environments are two requests, answered in either order: the trigger shows the cluster
    // as soon as the clusters arrive, and its environment once the environments do.
    await waitFor(() => expect(screen.getByRole('button', { name: /prod-emea/ })).toHaveTextContent('Production'));
    const trigger = screen.getByRole('button', { name: /prod-emea/ });
    expect(trigger).toHaveTextContent('Degraded');
    expect(trigger).toHaveAccessibleName(/2 nodes/);
  });

  it('shows the name and the environment alone for a healthy cluster, and the name alone without an environment', async () => {
    mockApi();
    const { unmount } = renderAppAt('/clusters/c1/subscriptions', [QUEUES]);
    await waitFor(() => expect(screen.getByRole('button', { name: /prod-emea/ })).toHaveTextContent('Production'));
    expect(screen.getByRole('button', { name: /prod-emea/ }).textContent).toMatch(
      /^prod-emea\s*Production\s*Degraded$/,
    );
    unmount();

    renderAppAt('/clusters/c4/subscriptions', [QUEUES]);
    const trigger = await screen.findByRole('button', { name: 'Cluster scratch, 2 nodes, Healthy. Switch cluster' });
    expect(trigger.textContent?.trim()).toBe('scratch');
  });

  it('puts no "No environment" heading over the list when no environment is defined', async () => {
    const user = userEvent.setup();
    mockApi(SMALL.map((c) => ({ ...c, environmentId: null })));
    server.use(http.get('*/api/v1/environments', () => HttpResponse.json(paged([]))));
    renderAppAt('/clusters/c1/subscriptions', [QUEUES]);

    await user.click(await screen.findByRole('button', { name: /prod-emea/ }));
    const list = await screen.findByRole('listbox', { name: 'Clusters' });
    expect(within(list).getByRole('option', { name: /scratch/ })).toBeInTheDocument();
    expect(within(list).queryByText('No environment')).toBeNull();
  });

  it('names the open cluster with its environment, nodes and health, and what the button does', async () => {
    mockApi();
    renderAppAt('/clusters/c1/subscriptions', [QUEUES]);

    expect(
      await screen.findByRole('button', {
        name: 'Cluster prod-emea, Production, 2 nodes, Degraded. Switch cluster',
      }),
    ).toBeInTheDocument();
  });

  it('holds the place of the cluster at its final size while the clusters load', async () => {
    mockApi(SMALL, { latency: 150 });
    renderAppAt('/clusters/c1/subscriptions', [QUEUES]);

    const placeholder = (await screen.findByText('Loading clusters')).closest('div');
    const faceClass = placeholder?.className;
    expect(faceClass).toBeTruthy();

    const trigger = await screen.findByRole('button', { name: /prod-emea/ });
    // One class sets the box's size; the placeholder and the loaded trigger both carry it.
    expect(trigger.className).toBe(faceClass);
  });

  it('lists every cluster grouped by environment, each with its environment and health, and registration last', async () => {
    mockApi();
    const user = userEvent.setup();
    renderAppAt('/clusters/c1/subscriptions', [QUEUES]);
    await user.click(await screen.findByRole('button', { name: /prod-emea/ }));

    const list = await screen.findByRole('listbox', { name: 'Clusters' });
    const groups = within(list)
      .getAllByRole('group')
      .map((g) => g.getAttribute('aria-labelledby'))
      .map((id) => document.getElementById(id ?? '')?.textContent);
    expect(groups).toEqual(['Production', 'Staging', 'No environment']);

    const emea = await option(/prod-emea/);
    expect(emea).toHaveTextContent('2 nodes');
    expect(emea).toHaveTextContent('Degraded');
    expect(emea).toHaveAttribute('aria-selected', 'true');
    const options = within(list).getAllByRole('option');
    // The estate first, registration last.
    expect(options[0]).toHaveTextContent('All clusters');
    expect(options.at(-1)).toHaveTextContent('Register cluster');
  });

  it('keeps the view when another cluster is chosen', async () => {
    mockApi();
    const error = vi.spyOn(console, 'error');
    const user = userEvent.setup();
    const { router } = renderAppAt('/clusters/c1/subscriptions', [QUEUES]);
    await user.click(await screen.findByRole('button', { name: /prod-emea/ }));

    await user.click(await option(/stage-eu/));

    await screen.findByRole('button', { name: /stage-eu/ });
    expect(router.state.location.pathname).toBe('/clusters/c3/subscriptions');
    // Opening a cluster builds its queries while the shell is on screen: that must not update the shell mid-render.
    expect(error.mock.calls.map((call) => String(call[0]))).not.toContainEqual(
      expect.stringContaining('Cannot update a component'),
    );
  });

  it("keeps the view's filter when another cluster is chosen, and closes what was open", async () => {
    mockApi();
    const user = userEvent.setup();
    const view = defineFeature({
      ...QUEUES,
      nav: [
        { group: 'messaging', order: 1, label: 'Subscriptions', icon: IconList, path: 'subscriptions', keeps: ['q'] },
      ],
    });
    const { router } = renderAppAt('/clusters/c1/subscriptions?q=orders&subscription=a', [view]);
    await user.click(await screen.findByRole('button', { name: /prod-emea/ }));
    await user.click(await option(/stage-eu/));

    await waitFor(() => expect(router.state.location.pathname).toBe('/clusters/c3/subscriptions'));
    expect(router.state.location.search).toEqual({ q: 'orders' });
  });

  it('leads to the estate from "All clusters"', async () => {
    mockApi();
    const user = userEvent.setup();
    const { router } = renderAppAt('/clusters/c1/subscriptions', [QUEUES]);
    await user.click(await screen.findByRole('button', { name: /prod-emea/ }));

    await user.click(await option(/^All clusters/));

    await waitFor(() => expect(router.state.location.pathname).toBe('/'));
  });

  it("falls back to a cluster's home when its ledger says the view being kept does not apply", async () => {
    mockApi([
      cluster('c1', 'prod-emea'),
      cluster('c5', 'other-one', {
        system: { id: 'other', name: 'Other' },
        features: { 'artemis.configuration': 'NOT_APPLICABLE' },
      }),
    ]);
    const user = userEvent.setup();
    const { router } = renderAppAt('/clusters/c1/artemis/configuration', [ARTEMIS_ONLY]);
    await user.click(await screen.findByRole('button', { name: /prod-emea/ }));

    await user.click(await option(/other-one/));

    await waitFor(() => expect(router.state.location.pathname).toBe('/clusters/c5'));
  });

  it('keeps a system-only view when the other cluster runs the same system', async () => {
    mockApi([cluster('c1', 'prod-emea'), cluster('c2', 'prod-apac')]);
    const user = userEvent.setup();
    const { router } = renderAppAt('/clusters/c1/artemis/configuration', [ARTEMIS_ONLY]);
    await user.click(await screen.findByRole('button', { name: /prod-emea/ }));

    await user.click(await option(/prod-apac/));

    await waitFor(() => expect(router.state.location.pathname).toBe('/clusters/c2/artemis/configuration'));
  });

  it('is operated by keyboard alone: arrows open it, the search takes focus, Enter chooses, Escape returns focus', async () => {
    mockApi();
    const user = userEvent.setup();
    const { router } = renderAppAt('/clusters/c1/subscriptions', [QUEUES]);
    const trigger = await screen.findByRole('button', { name: /prod-emea/ });

    trigger.focus();
    await user.keyboard('{ArrowDown}');
    const search = await screen.findByRole('textbox', { name: 'Search clusters' });
    await waitFor(() => expect(search).toHaveFocus());
    fireEvent.change(search, { target: { value: 'apac' } });
    expect(await option(/prod-apac/)).toBeInTheDocument();
    expect(screen.queryByRole('option', { name: /stage-eu/ })).toBeNull();
    await user.keyboard('{Enter}');

    await screen.findByRole('button', { name: /prod-apac/ });
    expect(router.state.location.pathname).toBe('/clusters/c2/subscriptions');

    await user.keyboard('{ArrowDown}{Escape}');
    await waitFor(() => expect(screen.getByRole('button', { name: /prod-apac/ })).toHaveFocus());
    expect(screen.getByRole('button', { name: /prod-apac/ })).toHaveAttribute('aria-expanded', 'false');
  });

  it('says so when no cluster matches the search', async () => {
    mockApi();
    const user = userEvent.setup();
    renderAppAt('/clusters/c1/subscriptions', [QUEUES]);
    await user.click(await screen.findByRole('button', { name: /prod-emea/ }));

    fireEvent.change(await screen.findByRole('textbox', { name: 'Search clusters' }), {
      target: { value: 'zzz' },
    });

    expect(await screen.findByText('No cluster matches "zzz".')).toBeInTheDocument();
  });

  it('says no cluster is registered yet when there is none, and offers the estate and registration', async () => {
    mockApi([]);
    const user = userEvent.setup();
    renderAppAt('/inbox');
    await user.click(await screen.findByRole('button', { name: /All clusters/ }));

    expect(await screen.findByText('No clusters are registered yet.')).toBeInTheDocument();
    expect(await option('Register cluster')).toBeEnabled();
  });

  it('lists registration disabled, with its reason, for someone without cluster:write', async () => {
    mockApi();
    server.use(
      http.get('*/api/v1/auth/me', () =>
        HttpResponse.json({
          id: 'u2',
          username: 'reader',
          mustChangePassword: false,
          grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['cluster:read'] }],
        }),
      ),
    );
    const user = userEvent.setup();
    renderAppAt('/inbox');
    await user.click(await screen.findByRole('button', { name: /All clusters/ }));

    const register = await option(/Register cluster/);
    await waitFor(() => expect(register).toHaveAttribute('aria-disabled', 'true'));
    expect(register).toHaveTextContent('Needs the cluster:write permission');
  });

  it('says why the list failed, keeps the estate in the trigger, and retries from the menu', async () => {
    mockApi();
    let failing = true;
    server.use(
      http.get('*/api/v1/clusters', () =>
        failing
          ? HttpResponse.json({ status: 500, title: 'Server error', detail: 'The database is down' }, { status: 500 })
          : HttpResponse.json(paged(SMALL)),
      ),
    );
    const user = userEvent.setup();
    renderAppAt('/inbox');
    await user.click(await screen.findByRole('button', { name: /clusters could not be loaded/ }));

    // One sentence, the server's own cause, and a retry that reads as one.
    expect(await screen.findByText('The database is down')).toBeInTheDocument();
    failing = false;
    await user.click(await option('Try again'));

    await user.click(await screen.findByRole('button', { name: 'All clusters. Switch cluster' }));
    expect(await option(/prod-emea/)).toBeInTheDocument();
  });

  it("says the health the cluster's own read gives, so it agrees with the notices under it", async () => {
    mockApi();
    server.use(
      http.get('*/api/v1/clusters/c1', () =>
        HttpResponse.json(detailOf(SMALL[0], { level: 'CRITICAL', splitBrain: 'CRITICAL' })),
      ),
    );
    renderAppAt('/clusters/c1/subscriptions', [QUEUES]);

    expect(
      await screen.findByRole('button', { name: 'Cluster prod-emea, Production, 2 nodes, Critical. Switch cluster' }),
    ).toBeInTheDocument();
  });

  it('says the health is unknown when the cluster could not be read', async () => {
    mockApi();
    server.use(
      http.get('*/api/v1/clusters/c1', () =>
        HttpResponse.json({ status: 500, title: 'Server error', detail: 'Read failed' }, { status: 500 }),
      ),
    );
    renderAppAt('/clusters/c1/subscriptions', [QUEUES]);

    expect(
      await screen.findByRole('button', {
        name: 'Cluster prod-emea, Production, 2 nodes, Health unknown. Switch cluster',
      }),
    ).toBeInTheDocument();
  });

  it('rests the cursor on nothing when the search matches no cluster, so Enter registers nothing', async () => {
    mockApi();
    const user = userEvent.setup();
    renderAppAt('/inbox');
    await user.click(await screen.findByRole('button', { name: /All clusters/ }));
    await user.type(screen.getByRole('textbox', { name: 'Search clusters' }), 'zz-nothing');

    expect(await screen.findByText('No cluster matches "zz-nothing".')).toBeInTheDocument();
    expect(screen.getByRole('option', { name: /Register cluster/ })).not.toHaveAttribute('data-combobox-selected');
  });

  it('names a cluster the list does not hold as unknown', async () => {
    mockApi();
    renderAppAt('/clusters/gone/subscriptions', [QUEUES]);

    expect(await screen.findByRole('button', { name: 'Unknown cluster. Switch cluster' })).toBeInTheDocument();
  });

  it('prefetches a cluster when the pointer reaches its option, so entering it paints at once', async () => {
    mockApi();
    const detail = vi.fn();
    server.use(
      http.get('*/api/v1/clusters/c3', () => {
        detail();
        return HttpResponse.json({ status: 404, title: 'Not found' }, { status: 404 });
      }),
    );
    const user = userEvent.setup();
    renderAppAt('/inbox');
    await user.click(await screen.findByRole('button', { name: /All clusters/ }));

    await user.hover(await option(/stage-eu/));

    await waitFor(() => expect(detail).toHaveBeenCalled());
  });

  it('scales to dozens of clusters: all are listed, and the search narrows them', async () => {
    const many = Array.from({ length: 40 }, (_, i) =>
      cluster(`m${i}`, `cluster-${String(i).padStart(2, '0')}`, { environmentId: i % 2 ? 'e-prod' : 'e-stage' }),
    );
    mockApi(many);
    const user = userEvent.setup();
    renderAppAt('/clusters/m0/subscriptions', [QUEUES]);
    await user.click(await screen.findByRole('button', { name: /cluster-00/ }));

    const list = await screen.findByRole('listbox', { name: 'Clusters' });
    expect(within(list).getAllByRole('option')).toHaveLength(42);

    fireEvent.change(screen.getByRole('textbox', { name: 'Search clusters' }), {
      target: { value: 'cluster-3' },
    });
    expect(within(list).getAllByRole('option')).toHaveLength(11);
  });

  it('opens the registration page from the end of the list', async () => {
    mockApi();
    const user = userEvent.setup();
    renderAppAt('/clusters/c1/subscriptions', [QUEUES, clustersFeature]);
    await user.click(await screen.findByRole('button', { name: /prod-emea/ }));

    await user.click(await option('Register cluster'));

    expect(await screen.findByRole('heading', { name: 'Register a cluster', level: 1 })).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });
});
