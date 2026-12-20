import { http, HttpResponse } from 'msw';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import { paged } from '../../kernel/api/paging.ts';
import { ledger } from '../../test/features.ts';
import { manifestHandler } from '../../test/manifest.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { ARTEMIS_KINDS, ARTEMIS_SYSTEM, subscriptionIdentity } from '../../test/wire.ts';

const CLUSTER = {
  id: 'c1',
  name: 'prod-emea',
  health: 'OK',
  reachability: 'REACHABLE',
  nodeCount: 1,
  updatedAt: '2026-01-01T00:00:00Z',
  environmentId: null,
  system: ARTEMIS_SYSTEM,
  kinds: ARTEMIS_KINDS,
  features: {},
};

const ROW = {
  cluster: { id: 'c1', name: 'prod-emea', system: ARTEMIS_SYSTEM.id },
  subscription: {
    ...subscriptionIdentity('orders'),
    kind: 'artemis.queue',
    kindLabel: { singular: 'Queue', plural: 'Queues' },
    allowedActions: ['subscription:read', 'subscription:purge', 'message:read'],
    durable: true,
    backlog: { value: 7, accuracy: 'EXACT', reason: null, breakdown: false },
    totalConsumerCount: 1,
    totalDeliveringCount: 0,
    totalScheduledCount: 0,
    nodesPresent: 1,
    nodesTotal: 1,
    paused: false,
    perNode: [],
  },
};

describe('the estate Subscriptions page in the composed app', () => {
  beforeEach(() => {
    server.use(
      manifestHandler(),
      http.get('*/api/v1/auth/me', () =>
        HttpResponse.json({
          id: 'u1',
          username: 'op',
          mustChangePassword: false,
          grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['*'] }],
        }),
      ),
      http.get('*/api/v1/clusters', () => HttpResponse.json(paged([CLUSTER]))),
      http.get('*/api/v1/clusters/c1', () =>
        HttpResponse.json({ ...CLUSTER, topology: { nodes: [] }, features: ledger() }),
      ),
      http.get('*/api/v1/environments', () => HttpResponse.json(paged([]))),
      http.get('*/api/v1/alerts/firing/counts', () => HttpResponse.json(paged([]))),
      http.get('*/api/v1/subscriptions', () =>
        HttpResponse.json({ data: [ROW], count: 1, page: 1, pageSize: 50, hasNext: false }),
      ),
    );
  });

  // The row actions need the action host, which only a cluster's layout used to provide: the page failed with
  // "useActionHost needs an ActionHostProvider above it" outside any cluster.
  it("opens a row's actions instead of failing outside a cluster", async () => {
    const user = userEvent.setup();
    renderAppAt('/subscriptions');

    await user.click(await screen.findByRole('button', { name: 'Actions for orders' }));

    expect(await screen.findByRole('menuitem', { name: /Browse messages/ })).toBeInTheDocument();
    expect(screen.queryByText(/An unexpected error occurred/)).not.toBeInTheDocument();
  });
});
