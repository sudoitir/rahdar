import { beforeEach, describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { paged } from '../../kernel/api/paging.ts';
import { ARTEMIS_KINDS, ARTEMIS_SYSTEM } from '../../test/wire.ts';
import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import type { ClusterSummary } from './api.ts';

let search: Record<string, unknown> = {};
const navigate = vi.fn();
vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useSearch: () => search,
  useNavigate: () => navigate,
  Link: ({ children, to, search }: { children: React.ReactNode; to?: string; search?: Record<string, string> }) => (
    <a href={`${to ?? ''}?${new URLSearchParams(search ?? {})}`}>{children}</a>
  ),
}));

const { ClustersPage } = await import('./EstateView.tsx');

const AVAILABLE = { status: 'AVAILABLE', reason: 'ok', brokerXmlSnippet: null };
const OTHER_SYSTEM = { id: 'other', name: 'Other Broker' };
/** What a second system offers: its subscriptions can be paused but not purged. */
const OTHER_KINDS = [
  {
    id: 'other.stream',
    resourceClass: 'SUBSCRIPTION',
    partitioned: false,
    label: { singular: 'Stream', plural: 'Streams' },
    verbs: ['pause', 'resume'],
  },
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
    system: ARTEMIS_SYSTEM,
    kinds: ARTEMIS_KINDS,
    views: ['dead-letters', 'transfers'],
    ...over,
  };
}

const ARTEMIS = cluster('c1', 'prod-emea');
const OTHER = cluster('c2', 'edge-eu', { system: OTHER_SYSTEM, kinds: OTHER_KINDS, health: 'DEGRADED' });

function detail(c: ClusterSummary) {
  return {
    ...c,
    topology: { nodes: [] },
    capabilities: {
      managementRead: AVAILABLE,
      managementWrite: AVAILABLE,
      notifications: AVAILABLE,
      messageIo: AVAILABLE,
      slowConsumerDetection: AVAILABLE,
      versionGates: [],
    },
  };
}

function mockApi(clusters: ClusterSummary[]) {
  server.use(
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'op',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['*'] }],
      }),
    ),
    http.get('*/api/v1/clusters', () => HttpResponse.json(paged(clusters))),
    http.get('*/api/v1/environments', () => HttpResponse.json(paged([]))),
    ...clusters.map((c) => http.get(`*/api/v1/clusters/${c.id}`, () => HttpResponse.json(detail(c)))),
  );
}

beforeEach(() => {
  search = {};
  navigate.mockReset();
});

describe('the estate Clusters page', () => {
  it('lists clusters of two systems with comparable health', async () => {
    mockApi([ARTEMIS, OTHER]);
    renderWithProviders(<ClustersPage />);

    const clusters = await screen.findByRole('table', { name: 'Clusters' });
    expect(within(clusters).getByRole('link', { name: 'prod-emea' })).toBeInTheDocument();
    expect(within(clusters).getByRole('link', { name: 'edge-eu' })).toBeInTheDocument();
    expect(within(clusters).getByText(ARTEMIS_SYSTEM.name)).toBeInTheDocument();
    expect(within(clusters).getByText('Other Broker')).toBeInTheDocument();
    expect(within(clusters).getByText('Healthy')).toBeInTheDocument();
    expect(within(clusters).getByText('Degraded')).toBeInTheDocument();
  });

  it('says why the clusters could not be read, and retries', async () => {
    let failing = true;
    mockApi([ARTEMIS]);
    server.use(
      http.get('*/api/v1/clusters', () =>
        failing
          ? HttpResponse.json({ title: 'Error', detail: 'The cluster store is down.' }, { status: 500 })
          : HttpResponse.json(paged([ARTEMIS])),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(<ClustersPage />);

    expect(await screen.findByText('The cluster store is down.')).toBeInTheDocument();
    failing = false;
    await user.click(screen.getByRole('button', { name: 'Retry' }));
    expect(await screen.findByRole('link', { name: 'prod-emea' })).toBeInTheDocument();
  });

  it('says so when a cluster is not answering', async () => {
    const silent = cluster('c3', 'dark-site', { health: 'UNKNOWN' });
    mockApi([ARTEMIS, silent]);
    renderWithProviders(<ClustersPage />);

    const clusters = await screen.findByRole('table', { name: 'Clusters' });
    expect(within(clusters).getByText('Not answering')).toBeInTheDocument();
    expect(await screen.findByText(/Rahdar has no answer from the brokers of dark-site/)).toBeInTheDocument();
  });

  it('heads the Clusters page with Register cluster, leading to the registration page', async () => {
    mockApi([ARTEMIS]);
    renderWithProviders(<ClustersPage />);

    expect(await screen.findByRole('heading', { level: 1, name: 'Clusters' })).toBeInTheDocument();
    expect(await screen.findByRole('link', { name: 'Register cluster' })).toHaveAttribute(
      'href',
      expect.stringMatching(/^\/clusters\/new/),
    );
  });

  it('keeps Register cluster visible and disabled, with the reason, without cluster:write', async () => {
    mockApi([ARTEMIS]);
    server.use(
      http.get('*/api/v1/auth/me', () =>
        HttpResponse.json({
          id: 'u2',
          username: 'viewer',
          mustChangePassword: false,
          grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['cluster:read'] }],
        }),
      ),
    );
    renderWithProviders(<ClustersPage />);

    await waitFor(() => expect(screen.getByRole('button', { name: 'Register cluster' })).toBeDisabled());
    expect(screen.getByRole('button', { name: 'Why registering a cluster is unavailable' })).toBeInTheDocument();
  });
  it('teaches what a cluster is and offers to register one when the estate is empty', async () => {
    mockApi([]);
    renderWithProviders(<ClustersPage />);

    expect(await screen.findByText('No clusters yet')).toBeInTheDocument();
    expect(await screen.findAllByRole('link', { name: 'Register cluster' })).not.toHaveLength(0);
  });
});
