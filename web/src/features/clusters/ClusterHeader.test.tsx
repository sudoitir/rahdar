import { Suspense } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { ledger } from '../../test/features.ts';
import { http, HttpResponse } from 'msw';
import { screen, waitFor } from '@testing-library/react';

import { renderWithProviders } from '../../test/render.tsx';
import { holding } from '../../test/access.ts';
import { server } from '../../test/setup.ts';
import { ARTEMIS_SYSTEM } from '../../test/wire.ts';

/** The page the header is above, which decides whether it repeats the health summary the page already shows. */
const here = vi.hoisted(() => ({ pathname: '/clusters/c1/subscriptions' }));

// A plain anchor and a fixed address: the router is not under test.
vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
  useLocation: ({ select }: { select?: (location: { pathname: string }) => unknown } = {}) =>
    select ? select(here) : here,
}));

const { ClusterHeader } = await import('./ClusterHeader.tsx');

function mockCluster(over: object = {}) {
  server.use(
    holding('environment:read'),
    http.get('*/api/v1/clusters/c1', () =>
      HttpResponse.json({
        id: 'c1',
        name: 'prod-eu',
        system: ARTEMIS_SYSTEM,
        environmentId: 'e1',
        topology: { nodes: [{ endpoints: [{}, {}] }] },
        health: { level: 'OK', splitBrain: 'NONE', notes: [], credentialRejections: [] },
        features: ledger(),
        ...over,
      }),
    ),
  );
}

/** The layout's one Suspense is what holds the column back until the cluster is known: here, a marker. */
async function renderHeader() {
  renderWithProviders(
    <Suspense fallback={<p>Loading the cluster</p>}>
      <ClusterHeader clusterId="c1" />
    </Suspense>,
  );
  await waitFor(() => expect(screen.queryByText('Loading the cluster')).not.toBeInTheDocument());
}

describe('ClusterHeader', () => {
  it('says nothing, in no heading, when the cluster is healthy and its features are current', async () => {
    mockCluster();
    await renderHeader();

    expect(screen.queryByRole('status')).toBeNull();
    expect(screen.queryByRole('alert')).toBeNull();
    expect(screen.queryAllByRole('heading')).toHaveLength(0);
  });

  it('shows a degraded cluster as a status notice with the way to its topology', async () => {
    mockCluster({
      health: {
        level: 'DEGRADED',
        splitBrain: 'NONE',
        notes: ['A managed endpoint is stopped or unreachable.', 'artemis-secondary has not answered.'],
        credentialRejections: [],
      },
    });
    await renderHeader();

    const notice = screen.getByRole('status');
    expect(notice).toHaveTextContent('This cluster is degraded');
    expect(notice).toHaveTextContent(
      'A managed endpoint is stopped or unreachable.; artemis-secondary has not answered.',
    );
    expect(screen.getByRole('link', { name: 'Open Topology' })).toHaveAttribute('href', '/clusters/c1/topology');
  });

  it('writes a timestamp in a note the way the console writes a time, not as the server sent it', async () => {
    mockCluster({
      health: {
        level: 'DEGRADED',
        splitBrain: 'NONE',
        notes: ['artemis-primary has not answered since 2026-12-01T03:04:05.123456789Z.'],
        credentialRejections: [],
      },
    });
    await renderHeader();

    const note = screen.getByText(/has not answered since/);
    expect(note).not.toHaveTextContent('T03:04:05.123456789Z');
    expect(note).toHaveTextContent(/2026-12-01 \d\d:04:05|01\/12\/2026|2026/);
  });

  it('announces a split brain as an alert and lists what is wrong', async () => {
    mockCluster({
      health: {
        level: 'CRITICAL',
        splitBrain: 'CRITICAL',
        notes: ['Both nodes are serving'],
        credentialRejections: [],
      },
    });
    await renderHeader();

    const alert = screen.getByRole('alert');
    expect(alert).toHaveTextContent('Two nodes are live in one pair');
    expect(alert).toHaveTextContent('Both nodes are serving');
    expect(screen.getByRole('link', { name: 'Open Topology' })).toBeInTheDocument();
  });

  it.each(['/clusters/c1', '/clusters/c1/', '/clusters/c1/topology'])(
    'leaves the health to the summary on %s, which says the same with the same action',
    async (pathname) => {
      here.pathname = pathname;
      mockCluster({
        health: {
          level: 'CRITICAL',
          splitBrain: 'CRITICAL',
          notes: ['Both nodes are serving'],
          credentialRejections: [],
        },
      });
      await renderHeader();

      expect(screen.queryByRole('alert')).toBeNull();
      expect(screen.queryByRole('status')).toBeNull();
      here.pathname = '/clusters/c1/subscriptions';
    },
  );

  it('still says the features are from the last check on the Overview', async () => {
    here.pathname = '/clusters/c1';
    mockCluster({ features: { ...ledger(), stale: true, assessedAt: '2026-12-01T03:04:05Z' } });
    await renderHeader();

    expect(screen.getByRole('status')).toHaveTextContent("This cluster's features are from its last check");
    here.pathname = '/clusters/c1/subscriptions';
  });

  it('names the account the brokers rejected and links to the connection settings', async () => {
    mockCluster({
      health: {
        level: 'DEGRADED',
        splitBrain: 'NONE',
        notes: [
          "The brokers rejected the management account on every node. Update it in the cluster's Connection settings.",
        ],
        credentialRejections: [{ account: 'MANAGEMENT', nodeNames: ['broker-1', 'broker-2'] }],
      },
    });
    await renderHeader();

    expect(screen.getByText(/rejected the management account on every node/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open the connection settings' })).toHaveAttribute(
      'href',
      '/clusters/c1/settings?tab=clusters-connection',
    );
  });

  it('offers no link to the settings when nothing was rejected', async () => {
    mockCluster({
      health: {
        level: 'CRITICAL',
        splitBrain: 'CRITICAL',
        notes: ['Both nodes are serving'],
        credentialRejections: [],
      },
    });
    await renderHeader();

    expect(screen.queryByRole('link', { name: 'Open the connection settings' })).toBeNull();
  });

  it('says the features are from the last check when the cluster could not be reached for it', async () => {
    mockCluster({ features: { ...ledger(), stale: true, assessedAt: '2026-12-01T03:04:05Z' } });
    await renderHeader();

    expect(screen.getByRole('status')).toHaveTextContent("This cluster's features are from its last check");
  });
});
