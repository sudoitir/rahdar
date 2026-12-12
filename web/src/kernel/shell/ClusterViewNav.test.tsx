import type { ReactNode } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';

import { KAFKA_KINDS, KAFKA_SYSTEM, RABBITMQ_KINDS, RABBITMQ_SYSTEM } from '../../test/wire.ts';
import { ledger } from '../../test/features.ts';
import { manifestHandler } from '../../test/manifest.ts';
import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { paged } from '../api/paging.ts';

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
