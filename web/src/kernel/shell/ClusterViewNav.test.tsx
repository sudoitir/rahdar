import type { ReactNode } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import { useQuery, useSuspenseQuery } from '@tanstack/react-query';
import { createRoute } from '@tanstack/react-router';

import { ARTEMIS_SYSTEM, KAFKA_KINDS, KAFKA_SYSTEM, RABBITMQ_KINDS, RABBITMQ_SYSTEM } from '../../test/wire.ts';
import { ledger } from '../../test/features.ts';
import { manifestHandler } from '../../test/manifest.ts';
import { renderAppAt, renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { paged, requestAll } from '../api/paging.ts';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { request } from '../api/request.ts';
import { CONTRACT, defineFeature } from '../feature.ts';
import { clusterRoute } from '../routing/roots.ts';

vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  Link: ({ children, to, 'aria-label': ariaLabel }: { children: ReactNode; to: string; 'aria-label'?: string }) => (
    <a href={to} aria-label={ariaLabel}>
      {children}
    </a>
  ),
}));

const { ClusterViewNav } = await import('./ClusterViewNav.tsx');

function mockApi({
  disabled = [],
  permissions = ['*'],
  firing = [],
}: {
  disabled?: string[];
  permissions?: string[];
  firing?: { clusterId: string; firing: number }[];
} = {}) {
  server.use(
    manifestHandler(disabled),
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'operator',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions }],
      }),
    ),
    http.get('*/api/v1/alerts/firing/counts', () => HttpResponse.json(paged(firing))),
  );
}

describe('ClusterViewNav', () => {
  it('lists views under their group titles, in the fixed group order, with no headings of its own', async () => {
    mockApi();
    renderWithProviders(<ClusterViewNav clusterId="c1" collapsed={false} />);

    await screen.findByRole('link', { name: 'Topology' });
    const names = ['Observe', 'Messaging', 'Resources', 'Configuration', 'Activity'];
    expect(screen.getAllByRole('group')).toEqual(names.map((name) => screen.getByRole('group', { name })));
    // The page's headings are the page's own, starting at its one h1.
    expect(screen.queryAllByRole('heading')).toHaveLength(0);
    const messaging = screen.getByRole('group', { name: 'Messaging' });
    expect(
      within(messaging)
        .getAllByRole('link')
        .map((link) => link.textContent),
    ).toEqual(['Subscriptions', 'Dead letters', 'Transfers', 'SQL Console']);
  });

  it("leaves out a disabled feature's views, and a group left with none", async () => {
    mockApi({ disabled: ['sql', 'events', 'audit', 'bulk'] });
    renderWithProviders(<ClusterViewNav clusterId="c1" collapsed={false} />);

    expect(await screen.findByRole('link', { name: 'Subscriptions' })).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('group', { name: 'Activity' })).not.toBeInTheDocument());
    expect(screen.queryByRole('link', { name: 'SQL Console' })).not.toBeInTheDocument();
  });

  it('lists nothing until the cluster says which system it runs, so the list does not jump', async () => {
    mockApi();
    renderWithProviders(<ClusterViewNav clusterId="c1" collapsed={false} />);

    const nav = screen.getByRole('navigation', { name: 'Cluster views' });
    expect(nav).toHaveAttribute('aria-busy', 'true');
    expect(within(nav).queryAllByRole('link')).toHaveLength(0);
    expect(await screen.findByRole('link', { name: 'Subscriptions' })).toBeInTheDocument();
  });

  it('keeps a view the operator cannot read listed and disabled, with the reason', async () => {
    mockApi({ permissions: ['cluster:read'] });
    renderWithProviders(<ClusterViewNav clusterId="c1" collapsed={false} />);

    const alerts = await screen.findByRole('link', { name: 'Alerts', description: /alert:read/ });
    expect(alerts).toHaveAttribute('aria-disabled', 'true');
    // Focusable, so the reason is reachable by keyboard.
    expect(alerts).toHaveAttribute('tabindex', '0');
    expect(screen.getByRole('link', { name: 'Subscriptions' })).not.toHaveAttribute('aria-disabled');
  });

  it('keeps each group and view named when the nav is collapsed', async () => {
    mockApi();
    renderWithProviders(<ClusterViewNav clusterId="c1" collapsed />);

    expect(await screen.findByRole('group', { name: 'Observe' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Topology' })).toBeInTheDocument();
  });

  it('shows the firing count badge on the Alerts item when this cluster has open firings', async () => {
    mockApi({
      firing: [
        { clusterId: 'c1', firing: 3 },
        { clusterId: 'c2', firing: 1 },
      ],
    });
    renderWithProviders(<ClusterViewNav clusterId="c1" collapsed={false} />);

    expect(await screen.findByText('3')).toBeInTheDocument();
  });

  it('shows no badge when this cluster has nothing firing', async () => {
    mockApi({ firing: [{ clusterId: 'c2', firing: 1 }] });
    renderWithProviders(<ClusterViewNav clusterId="c1" collapsed={false} />);

    await screen.findByRole('link', { name: 'Alerts' });
    expect(screen.queryByText('1')).not.toBeInTheDocument();
  });

  it("lists a system-only view for a cluster of that system and leaves it out for another system's", async () => {
    mockApi();
    const { unmount } = renderWithProviders(<ClusterViewNav clusterId="c1" collapsed={false} />);
    expect(await screen.findByRole('link', { name: 'Configuration' })).toHaveAttribute(
      'href',
      '/clusters/c1/artemis/configuration',
    );
    expect(screen.getByRole('link', { name: 'Setup review' })).toBeInTheDocument();
    unmount();

    server.use(
      http.get('*/api/v1/clusters/c1', () =>
        HttpResponse.json({
          id: 'c1',
          name: 'c1',
          system: KAFKA_SYSTEM,
          kinds: KAFKA_KINDS,
          features: ledger(
            {
              'dead-letters': 'NOT_APPLICABLE',
              transfers: 'NOT_APPLICABLE',
              'resources.connections': 'NOT_APPLICABLE',
            },
            {},
            'kafka',
          ),
        }),
      ),
    );
    renderWithProviders(<ClusterViewNav clusterId="c1" collapsed={false} />);

    await screen.findByRole('link', { name: 'Consumer groups' });
    // A Kafka cluster is reached by bootstrap servers: no Artemis-shaped view is listed for it.
    for (const name of ['Routes', 'Requests', 'Dead letters', 'Connections']) {
      expect(screen.queryByRole('link', { name })).not.toBeInTheDocument();
    }
    // What the Kafka system does have is listed.
    for (const name of [
      'Topology',
      'Destinations',
      'Consumers',
      'Channels',
      'Producers',
      'Consumer groups',
      'ACLs',
      'SQL Console',
    ]) {
      expect(screen.getByRole('link', { name })).toBeInTheDocument();
    }
    await waitFor(() => expect(screen.queryByRole('link', { name: 'Configuration' })).not.toBeInTheDocument());
    expect(screen.queryByRole('link', { name: 'Setup review' })).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Config diff' })).not.toBeInTheDocument();
    // The rail keeps the role word. Creating a subscription is not a Kafka action; creating a topic is the
    // destinations page's "New topic", not a second nav entry.
    expect(screen.getByRole('link', { name: 'Subscriptions' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'New subscription' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'New subscription' })).not.toBeInTheDocument();
  });

  it('lists the shared views of a RabbitMQ cluster and neither the Artemis-only nor the Kafka-only ones', async () => {
    mockApi();
    server.use(
      http.get('*/api/v1/clusters/c1', () =>
        HttpResponse.json({
          id: 'c1',
          name: 'c1',
          system: RABBITMQ_SYSTEM,
          kinds: RABBITMQ_KINDS,
          features: ledger({}, {}, 'rabbitmq'),
        }),
      ),
    );
    renderWithProviders(<ClusterViewNav clusterId="c1" collapsed={false} />);

    await screen.findByRole('link', { name: 'Channels' });
    for (const name of [
      'Topology',
      'Subscriptions',
      'Destinations',
      'Consumers',
      'Channels',
      'Connections',
      'SQL Console',
    ]) {
      expect(screen.getByRole('link', { name })).toBeInTheDocument();
    }
    // A RabbitMQ cluster has no producers, and none of the views that read one other system.
    for (const name of [
      'Producers',
      'Routes',
      'Requests',
      'Dead letters',
      'Configuration',
      'Setup review',
      'Consumer groups',
      'ACLs',
      'Cluster',
    ]) {
      expect(screen.queryByRole('link', { name })).not.toBeInTheDocument();
    }
  });
});

/** A notice that reads the cluster with a suspending query, as the clusters feature's header does. */
function StubNotice({ clusterId }: Readonly<{ clusterId: string }>) {
  const { data } = useSuspenseQuery({
    queryKey: ['stub-cluster', clusterId],
    queryFn: () => request<{ health: { level: string } }>(`/clusters/${clusterId}`),
  });
  return data.health.level === 'DEGRADED' ? <output>This cluster is degraded</output> : null;
}

/** A cheap view of a cluster, so what is under test is the layout around it: its page header is the page's h1. */
const STUB = defineFeature({
  contract: CONTRACT,
  id: 'stub-view',
  slots: { 'cluster.header': [{ id: 'stub-view.notice', order: 1, Component: StubNotice }] },
  routes: {
    cluster: [
      createRoute({
        getParentRoute: () => clusterRoute,
        path: 'stub',
        component: () => <PageHeader title="Stub view" />,
      }),
    ],
  },
});

/** The clusters list, read as the header's switcher reads it, so it is in the cache beside the failed read. */
function ClustersList() {
  useQuery({ queryKey: ['clusters'], queryFn: () => requestAll('/clusters') });
  return null;
}

describe('a cluster that could not be read', () => {
  it('keeps its views, from what the clusters list says of it', async () => {
    mockApi();
    server.use(
      http.get('*/api/v1/clusters/c1', () => HttpResponse.json({ status: 500, title: 'Error' }, { status: 500 })),
      http.get('*/api/v1/clusters', () =>
        HttpResponse.json(
          paged([
            { id: 'c1', name: 'prod', health: 'OK', nodeCount: 2, system: ARTEMIS_SYSTEM, kinds: [], features: {} },
          ]),
        ),
      ),
    );
    renderWithProviders(
      <>
        <ClustersList />
        <ClusterViewNav clusterId="c1" collapsed={false} />
      </>,
    );

    const nav = screen.getByRole('navigation', { name: 'Cluster views' });
    expect(await within(nav).findByRole('link', { name: 'Topology' })).toBeInTheDocument();
    expect(nav).not.toHaveAttribute('aria-busy');
  });

  it('leaves the list empty and is not busy when the list does not hold it either', async () => {
    mockApi();
    server.use(
      http.get('*/api/v1/clusters/c1', () => HttpResponse.json({ status: 500, title: 'Error' }, { status: 500 })),
    );
    renderWithProviders(<ClusterViewNav clusterId="c1" collapsed={false} />);

    const nav = screen.getByRole('navigation', { name: 'Cluster views' });
    expect(nav).toHaveAttribute('aria-busy', 'true');
    await waitFor(() => expect(nav).not.toHaveAttribute('aria-busy'));
    expect(within(nav).queryAllByRole('link')).toHaveLength(0);
  });
});

describe('entering a cluster', () => {
  function mockEntry(detail: () => Response | Promise<Response>) {
    window.localStorage.clear();
    mockApi();
    server.use(
      http.get('*/api/v1/clusters', () => HttpResponse.json(paged([]))),
      http.get('*/api/v1/environments', () => HttpResponse.json(paged([]))),
      http.get('*/api/v1/clusters/c1', detail),
    );
  }

  it('paints the view and the cluster notice in one commit', async () => {
    mockEntry(() =>
      HttpResponse.json({
        id: 'c1',
        name: 'prod-emea',
        system: ARTEMIS_SYSTEM,
        environmentId: null,
        topology: { clusterId: 'c1', nodes: [] },
        health: {
          level: 'DEGRADED',
          splitBrain: 'NONE',
          notes: ['artemis-secondary has not answered.'],
          credentialRejections: [],
        },
        features: ledger(),
      }),
    );
    renderAppAt('/clusters/c1/stub', [STUB]);

    await screen.findByRole('heading', { level: 1, name: 'Stub view' });
    // Nothing arrives after the page has drawn: the notice is already there with the heading.
    expect(screen.getByText('This cluster is degraded')).toBeInTheDocument();
  });

  it('shows the route error, not the view, for a cluster that does not exist', async () => {
    mockEntry(() => HttpResponse.json({ status: 404, title: 'Not found' }, { status: 404 }));
    renderAppAt('/clusters/c1/stub', [STUB]);

    expect(await screen.findByRole('heading', { level: 1, name: 'This view failed to load' })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Stub view' })).toBeNull();
  });
});
