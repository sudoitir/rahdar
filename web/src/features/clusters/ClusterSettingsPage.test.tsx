import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import { beforeEach, describe, expect, it } from 'vitest';

import { manifestHandler } from '../../test/manifest.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { ARTEMIS_KINDS, ARTEMIS_SYSTEM, KAFKA_KINDS, KAFKA_SYSTEM } from '../../test/wire.ts';
import { paged } from '../../kernel/api/paging.ts';

/** A cluster's Settings (operator-ui spec, ADR-0235): only that cluster, through the composed app. */
const AVAILABLE = { status: 'AVAILABLE', reason: 'ok', brokerXmlSnippet: null };
const ARTEMIS = { id: 'c1', name: 'prod-emea', system: ARTEMIS_SYSTEM, kinds: ARTEMIS_KINDS };
const KAFKA = { id: 'c2', name: 'events-eu', system: KAFKA_SYSTEM, kinds: KAFKA_KINDS };
type Fixture = typeof ARTEMIS | typeof KAFKA;

const summary = (c: Fixture) => ({
  ...c,
  health: 'OK',
  nodeCount: 1,
  updatedAt: '2026-01-01T00:00:00Z',
  environmentId: null,
});

const detail = (c: Fixture) => ({
  ...c,
  description: null,
  topology: { clusterId: c.id, nodes: [] },
  capabilities: {
    managementRead: AVAILABLE,
    managementWrite: AVAILABLE,
    notifications: AVAILABLE,
    messageIo: AVAILABLE,
    slowConsumerDetection: AVAILABLE,
    versionGates: [],
  },
  health: {
    clusterId: c.id,
    level: 'OK',
    liveEndpointNames: [],
    splitBrain: 'NONE',
    replicationBehind: false,
    notes: [],
  },
});

describe("a cluster's Settings", () => {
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
      http.get('*/api/v1/alerts/firing/counts', () => HttpResponse.json(paged([]))),
      http.get('*/api/v1/environments', () => HttpResponse.json(paged([]))),
      http.get('*/api/v1/clusters', () => HttpResponse.json(paged([summary(ARTEMIS), summary(KAFKA)]))),
      http.get('*/api/v1/clusters/c1', () => HttpResponse.json(detail(ARTEMIS))),
      http.get('*/api/v1/clusters/c2', () => HttpResponse.json(detail(KAFKA))),
    );
  });

  it("lists only the cluster's own sections, with Remove cluster last and no Rahdar category", async () => {
    renderAppAt('/clusters/c1/settings');

    const list = await screen.findByRole('navigation', { name: 'Cluster settings sections' });
    await waitFor(() => expect(within(list).getByRole('link', { name: 'Message index' })).toBeInTheDocument());
    const links = within(list)
      .getAllByRole('link')
      .map((a) => a.textContent);
    expect(links[0]).toBe('Connection');
    expect(links).toContain('Connection capabilities');
    expect(links.at(-1)).toBe('Remove cluster');
    expect(links).not.toContain('Notification channels');
    expect(links).not.toContain('Clusters');
    expect(screen.getAllByRole('heading', { level: 1 }).map((h) => h.textContent)).toEqual(['Settings']);
  });

  it('leaves out a section for another system', async () => {
    renderAppAt('/clusters/c2/settings');

    const list = await screen.findByRole('navigation', { name: 'Cluster settings sections' });
    await within(list).findByRole('link', { name: 'Connection' });
    expect(within(list).queryByRole('link', { name: 'Message index' })).not.toBeInTheDocument();
  });
});
