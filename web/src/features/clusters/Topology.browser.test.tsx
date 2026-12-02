import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import { onlineManager, QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { screen, waitFor } from '@testing-library/react';
import { userEvent } from 'vitest/browser';
import {
  createMemoryHistory,
  createRootRoute,
  createRoute,
  createRouter,
  RouterProvider,
} from '@tanstack/react-router';

import { ApiError } from '../../kernel/api/request.ts';
import { keys as authKeys } from '../../kernel/auth/api.ts';
import { FeatureProvider } from '../../kernel/FeatureProvider.tsx';
import { axeViolations, contentWidth, Frame, renderThemed, SCHEMES, settle } from '../../test/browser.tsx';
import {
  ARTEMIS_BEHIND,
  ARTEMIS_HEALTHY,
  ARTEMIS_SPLIT,
  KAFKA_CAPPED,
  KAFKA_COMBINED,
  KAFKA_NOTES,
  KAFKA_RACKS,
  KAFKA_TROUBLE,
  NOTHING_ANSWERED,
  RABBIT_ALARM,
  RABBIT_SPLIT,
  graph,
  node,
} from '../../test/topologyGraphs.ts';
import { keys, type ClusterDetail, type TopologyGraph } from './api.ts';
import { DENSE_THRESHOLD } from './layout.ts';
import { TopologyView as Page } from './TopologyView.tsx';
import { validateTopologySearch } from './topologySearch.ts';

/**
 * The Topology page in a real browser at the narrowest window the console is designed for (1280 px beside
 * the expanded navigation), in both colour schemes, for every system and every state the page can reach: one
 * h1, no accessibility violations, nothing scrolling sideways, and the canvas's keyboard model on real focus.
 * No network: every query is answered from the seeded cache, from the typed reads in test/topologyGraphs.ts.
 * Each layout below is one state the visual pass captures.
 */
beforeAll(() => onlineManager.setOnline(false));
afterAll(() => onlineManager.setOnline(true));

const MANY = graph({
  system: 'kafka',
  groups: KAFKA_RACKS.groups,
  nodes: Array.from({ length: DENSE_THRESHOLD + 1 }, (_, i) =>
    node({
      id: `kafka:broker:${i}`,
      name: `broker-${String(i).padStart(2, '0')}`,
      groupIds: ['rack:a'],
      role: 'Broker',
    }),
  ),
  strip: { tone: 'ok', answered: DENSE_THRESHOLD + 1, total: DENSE_THRESHOLD + 1, items: [] },
});

const SEEDS = {
  artemis: ARTEMIS_HEALTHY,
  artemisBehind: ARTEMIS_BEHIND,
  artemisSplit: ARTEMIS_SPLIT,
  kafka: KAFKA_RACKS,
  kafkaCombined: KAFKA_COMBINED,
  kafkaTrouble: KAFKA_TROUBLE,
  kafkaNotes: KAFKA_NOTES,
  kafkaCapped: KAFKA_CAPPED,
  rabbitAlarm: RABBIT_ALARM,
  rabbitSplit: RABBIT_SPLIT,
  dense: MANY,
  empty: NOTHING_ANSWERED,
} satisfies Record<string, TopologyGraph>;

type Seed = keyof typeof SEEDS | 'loading' | 'error';

function seeded(seed: Seed): QueryClient {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false, staleTime: Infinity, gcTime: Infinity } },
  });
  client.setQueryData(authKeys.me, {
    id: 'u1',
    username: 'admin',
    mustChangePassword: false,
    grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['*'] }],
  });
  // The page waits for the cluster's own read, which its header shares: every state but a missing cluster has it.
  client.setQueryData(keys.detail('c1'), { id: 'c1', name: 'c1' } as ClusterDetail);
  if (seed === 'loading') return client;
  if (seed === 'error') {
    client
      .getQueryCache()
      .build(client, { queryKey: keys.topologyGraph('c1') })
      .setState({
        status: 'error',
        error: new ApiError(503, { title: 'Broker unreachable', detail: 'No broker answered the management call.' }),
        fetchStatus: 'idle',
      });
    return client;
  }
  client.setQueryData(keys.topologyGraph('c1'), SEEDS[seed]);
  return client;
}

function page(search: string) {
  const root = createRootRoute();
  const route = createRoute({
    getParentRoute: () => root,
    path: '/clusters/$clusterId/topology',
    validateSearch: validateTopologySearch,
    component: Page,
  });
  return createRouter({
    routeTree: root.addChildren([route]),
    history: createMemoryHistory({ initialEntries: [`/clusters/c1/topology${search}`] }),
  });
}

function mount(
  seed: Seed,
  search: string,
  scheme: (typeof SCHEMES)[number],
  router = page(search),
  client = seeded(seed),
) {
  return renderThemed(
    <QueryClientProvider client={client}>
      <FeatureProvider features={[]}>
        <Frame width={contentWidth(1280)} height={1600}>
          <RouterProvider router={router} />
        </Frame>
      </FeatureProvider>
    </QueryClientProvider>,
    scheme,
  );
}

const ALPHA = /^alpha\s*Live, serving\s*Primary/;
const BROKER_1 = /^broker-1\s/;

/** Every state the page reaches, each a capture for the visual pass: the seed it is drawn from and the address. */
const LAYOUTS = [
  { name: 'Artemis, healthy pairs', seed: 'artemis', search: '', ready: ALPHA },
  {
    name: 'Artemis, a backup behind and a node not managed, the node chosen',
    seed: 'artemisBehind',
    search: '?node=artemis:broker:b2',
    ready: ALPHA,
  },
  {
    name: 'Artemis, split brain',
    seed: 'artemisSplit',
    search: '?node=artemis:broker:a1',
    ready: /^alpha\s*Live, split brain/,
  },
  { name: 'Artemis as a table', seed: 'artemis', search: '?view=table', ready: null },
  { name: 'Kafka, brokers by rack with a controller quorum', seed: 'kafka', search: '', ready: BROKER_1 },
  {
    name: 'Kafka, brokers that are also the quorum: the band with its leader and lag',
    seed: 'kafkaCombined',
    search: '?node=kafka:broker:3',
    ready: BROKER_1,
  },
  {
    name: 'Kafka, a broker chosen: figures not reported',
    seed: 'kafka',
    search: '?node=kafka:broker:1',
    ready: BROKER_1,
  },
  {
    name: 'Kafka, partial: one broker not reached, copies out of sync and offline',
    seed: 'kafkaTrouble',
    search: '',
    ready: BROKER_1,
  },
  {
    name: 'Kafka, the unreachable broker chosen',
    seed: 'kafkaTrouble',
    search: '?node=kafka:broker:3',
    ready: BROKER_1,
  },
  { name: 'Kafka, ZooKeeper mode, pre-4.0 and topic names withheld', seed: 'kafkaNotes', search: '', ready: BROKER_1 },
  { name: 'Kafka, capped', seed: 'kafkaCapped', search: '', ready: BROKER_1 },
  { name: 'Kafka as a table', seed: 'kafkaTrouble', search: '?view=table&node=kafka:broker:3', ready: null },
  {
    name: 'RabbitMQ, a node over its memory limit',
    seed: 'rabbitAlarm',
    search: '?node=rabbitmq:broker:rabbit@r2',
    ready: /^rabbit@r1\s/,
  },
  {
    name: 'RabbitMQ, a network split with federation and a shovel',
    seed: 'rabbitSplit',
    search: '',
    ready: /^rabbit@r1\s/,
  },
  { name: 'RabbitMQ as a table', seed: 'rabbitSplit', search: '?view=table', ready: null },
  { name: 'reduced boxes', seed: 'dense', search: '', ready: /^broker-00\s/ },
  { name: 'reduced boxes as a table', seed: 'dense', search: '?view=table', ready: null },
  { name: 'nothing answered', seed: 'empty', search: '', ready: null },
  { name: 'loading', seed: 'loading', search: '', ready: null },
  { name: 'failed', seed: 'error', search: '', ready: null },
] as const satisfies ReadonlyArray<{ name: string; seed: Seed; search: string; ready: RegExp | null }>;

describe.each(LAYOUTS)('Topology, $name', ({ seed, search, ready }) => {
  describe.each(SCHEMES)('in the %s scheme at 1280 px', (scheme) => {
    it('has one h1, no accessibility violations and nothing scrolling sideways', async () => {
      const { container } = mount(seed, search, scheme);
      await screen.findByRole('heading', { level: 1, name: 'Topology' });
      if (ready) await screen.findAllByRole('button', { name: ready });
      else if (search.includes('view=table')) await screen.findByRole('grid', { name: 'Nodes' });
      await settle(() => `${container.querySelectorAll('button, [role="grid"]').length}:${container.scrollHeight}`);

      expect(screen.getAllByRole('heading', { level: 1 })).toHaveLength(1);
      expect(await axeViolations(container)).toEqual([]);
      expect(container.scrollWidth).toBeLessThanOrEqual(container.clientWidth + 1);
    });
  });
});

describe('Topology keyboard, in a real browser', () => {
  const box = (name: RegExp) => screen.getByRole('button', { name });

  it('is one tab stop, moves across and within columns, and keeps the focused box in view', async () => {
    mount('kafka', '', 'light');
    await screen.findByRole('button', { name: BROKER_1 });
    await waitFor(() => expect(box(BROKER_1).tabIndex).toBe(0));
    // Every box has a pressed state, which the view controls beside them do not.
    const stops = screen.getAllByRole('button', { pressed: false }).filter((b) => b.tabIndex === 0);
    expect(stops).toHaveLength(1);

    box(BROKER_1).focus();
    await userEvent.keyboard('{ArrowDown}');
    expect(box(/^broker-2\s/)).toHaveFocus();
    await userEvent.keyboard('{ArrowRight}');
    expect(box(/^broker-3\s/)).toHaveFocus();
    await userEvent.keyboard('{Home}');
    expect(box(BROKER_1)).toHaveFocus();
    await userEvent.keyboard('{End}');
    const last = box(/^controller-9\s/);
    expect(last).toHaveFocus();

    // Wherever the last box is in the pane, it ends up inside the canvas's frame.
    const frame = last.closest<HTMLElement>('[role="group"]')!;
    await waitFor(() => {
      const outer = frame.getBoundingClientRect();
      const at = last.getBoundingClientRect();
      expect(at.left).toBeGreaterThanOrEqual(outer.left - 1);
      expect(at.right).toBeLessThanOrEqual(outer.right + 1);
      expect(at.top).toBeGreaterThanOrEqual(outer.top - 1);
      expect(at.bottom).toBeLessThanOrEqual(outer.bottom + 1);
    });
  });

  it('keeps every box at least 24 px square', async () => {
    mount('rabbitSplit', '', 'dark');
    await screen.findByRole('button', { name: /^rabbit@r1\s/ });
    for (const b of screen.getAllByRole('button', { pressed: false })) {
      const r = b.getBoundingClientRect();
      expect(r.width).toBeGreaterThanOrEqual(24);
      expect(r.height).toBeGreaterThanOrEqual(24);
    }
  });

  it('chooses with Enter into the address and the panel, and Escape closes it and returns focus to the box', async () => {
    const router = page('');
    mount('artemis', '', 'light', router);
    await screen.findByRole('button', { name: ALPHA });
    box(/^alpha-backup\s/).focus();
    await userEvent.keyboard('{Enter}');
    await waitFor(() => expect(router.state.location.search).toEqual({ node: 'artemis:broker:a2' }));
    const panel = await screen.findByRole('region', { name: 'alpha-backup' });
    await waitFor(() => expect(panel).toHaveFocus());
    expect(box(/^alpha-backup\s/)).toHaveAttribute('aria-pressed', 'true');
    await userEvent.keyboard('{Escape}');
    await waitFor(() => expect(router.state.location.search).toEqual({}));
    expect(box(/^alpha-backup\s/)).toHaveFocus();
  });

  it('does not move a box when a refresh takes notices away', async () => {
    const client = seeded('rabbitSplit');
    mount('rabbitSplit', '', 'light', page(''), client);
    const box = () => screen.getByRole('button', { name: /^rabbit@r1\s/ });
    await screen.findByText('Partial read');
    await settle(() => String(box().getBoundingClientRect().top));
    const before = box().getBoundingClientRect().top;

    client.setQueryData(keys.topologyGraph('c1'), {
      ...RABBIT_SPLIT,
      complete: true,
      incompleteReason: null,
      notes: [],
      withheld: [],
      omittedEdges: 0,
    });
    await waitFor(() => expect(screen.queryByText('Partial read')).toBeNull());
    await settle(() => String(box().getBoundingClientRect().top));
    expect(box().getBoundingClientRect().top).toBe(before);
  });

  it('says "shown at reading size" and shows the overview below the diagram only when the diagram does not fit', async () => {
    mount('artemisSplit', '', 'light');
    await screen.findByRole('button', { name: /^alpha\s*Live, split brain/ });
    await settle(() => String(document.body.scrollHeight));
    expect(screen.queryByText(/Shown at reading size/)).toBeNull();
    expect(screen.queryByLabelText('Overview of the topology')).toBeNull();
  });

  it('never lets the overview cover a box: it sits below the diagram frame', async () => {
    mount('rabbitSplit', '', 'light');
    await screen.findByRole('button', { name: /^rabbit@r1\s/ });
    await screen.findByText(/Shown at reading size/);
    const map = await screen.findByLabelText('Overview of the topology');
    const frame = screen.getByRole('group', { name: 'Cluster topology' }).getBoundingClientRect();
    expect(map.getBoundingClientRect().top).toBeGreaterThanOrEqual(frame.bottom - 1);
  });
});
