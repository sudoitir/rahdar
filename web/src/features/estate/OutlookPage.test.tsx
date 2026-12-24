import { http, HttpResponse } from 'msw';
import { screen, within } from '@testing-library/react';
import { beforeEach, describe, expect, it } from 'vitest';

import { paged } from '../../kernel/api/paging.ts';
import { ledger } from '../../test/features.ts';
import { manifestHandler } from '../../test/manifest.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { ARTEMIS_KINDS, ARTEMIS_SYSTEM } from '../../test/wire.ts';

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

const cluster = { id: 'c1', name: 'prod-emea', system: ARTEMIS_SYSTEM.id };
const at = (hours: number) => new Date(Date.now() + hours * 3_600_000 + 60_000).toISOString();

function answer(over: object) {
  server.use(
    http.get('*/api/v1/estate/outlook', () =>
      HttpResponse.json({
        at: at(0),
        items: [],
        storageNotKnown: 0,
        storageNotReported: 0,
        notChecked: 0,
        clustersNotChecked: 0,
        readersNotSeen: false,
        ...over,
      }),
    ),
  );
  renderAppAt('/outlook');
}

describe('the estate Outlook page', () => {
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
    );
  });

  it('says what is lost, what expires and what fills up, and when', async () => {
    const group = { kind: 'LOST', cluster, subject: 'billing', subjectId: 'kafka.group-topic/billing/orders' };
    answer({
      storageNotKnown: 2,
      items: [
        { ...group, destination: 'orders', messages: 1200, since: at(-49) },
        { ...group, kind: 'EXPIRING', destination: 'orders', messages: 40, by: at(20) },
        { kind: 'STORAGE', cluster, subject: 'broker-a', by: at(24 * 9), usedPercent: 81 },
        { kind: 'STORAGE', cluster, subject: 'broker-b', by: null, usedPercent: 100 },
      ],
    });

    const grid = await screen.findByRole('grid', { name: 'Outlook' });
    expect((await within(grid).findAllByRole('link', { name: 'billing' }))[0]).toHaveAttribute(
      'href',
      expect.stringContaining('/clusters/c1/subscriptions?subscription='),
    );
    for (const words of [
      'Deleted unread',
      '≈ 1,200 messages',
      'May expire unread',
      'Any time within 20h',
      'In about 9 days',
      '81% of its limit',
      'Storage full',
      'Now',
    ]) {
      expect(within(grid).getByText(words)).toBeInTheDocument();
    }
    expect(screen.getByText('Storage of 2 nodes not known yet')).toBeInTheDocument();
  });

  it('does not say that nothing runs out while something is not known', async () => {
    answer({ notChecked: 3, readersNotSeen: true });
    expect(await screen.findByText('Nothing found so far')).toBeInTheDocument();
    expect(screen.getByText(/3 groups not checked · Kafka Streams groups not checked/)).toBeInTheDocument();
    expect(screen.queryByText('Nothing runs out')).not.toBeInTheDocument();
  });

  it('lists the database of Rahdar itself, which is on no cluster', async () => {
    answer({
      items: [{ kind: 'DATABASE', cluster: null, subject: 'Rahdar database', by: at(24 * 12), usedPercent: 70 }],
    });
    expect(await screen.findByText('History runs out of room')).toBeInTheDocument();
    expect(screen.getByText('In about 12 days')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Rahdar database' })).toHaveAttribute('href', '/admin?tab=data');
  });

  it('keeps both rows of a group whose topics may not be named', async () => {
    const hidden = { kind: 'LOST', cluster, subject: 'billing', subjectId: null, destination: null, since: at(-2) };
    answer({
      items: [
        { ...hidden, messages: 3 },
        { ...hidden, messages: 4 },
      ],
    });
    expect(await screen.findByText('≈ 3 messages')).toBeInTheDocument();
    expect(screen.getByText('≈ 4 messages')).toBeInTheDocument();
  });

  it('says when nothing runs out', async () => {
    answer({});
    expect(await screen.findByText('Nothing runs out')).toBeInTheDocument();
  });

  it('shows a failure as one', async () => {
    server.use(http.get('*/api/v1/estate/outlook', () => new HttpResponse(null, { status: 500 })));
    renderAppAt('/outlook');
    expect(await screen.findByRole('button', { name: /try again|retry/i })).toBeInTheDocument();
  });
});
