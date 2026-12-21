import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import { onlineManager, QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { screen, waitFor, within } from '@testing-library/react';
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
  KAFKA_100,
  KAFKA_COMBINED,
  KAFKA_NOTES,
  KAFKA_RACKS,
  KAFKA_TROUBLE,
  NOTHING_ANSWERED,
  RABBIT_ALARM,
  RABBIT_SPLIT,
  edge,
  kafkaCluster,
} from '../../test/topologyGraphs.ts';
import { ARTEMIS_SYSTEM, KAFKA_SYSTEM, RABBITMQ_SYSTEM } from '../../test/wire.ts';
import { keys, type ClusterDetail, type TopologyGraph } from './api.ts';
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

/** A pair whose members run different versions: its words and tone say so (the rolling upgrade). */
const ARTEMIS_MIXED: TopologyGraph = {
  ...ARTEMIS_HEALTHY,
  groups: ARTEMIS_HEALTHY.groups.map((g, i) =>
    i === 0 ? { ...g, tone: 'warn', words: 'Mixed versions: 2.43.0 and 2.44.0' } : g,
  ),
  notes: ['Mixed versions: 2.43.0 on 1 node, 2.44.0 on 3 nodes. An upgrade may be in progress.'],
};

/** A pair whose backup has not answered yet: its state is not known. */
const ARTEMIS_UNKNOWN: TopologyGraph = {
  ...ARTEMIS_HEALTHY,
  nodes: ARTEMIS_HEALTHY.nodes.map((n) =>
    n.id === 'artemis:broker:a2' ? { ...n, mark: null, tone: 'unknown', state: 'Not read yet', measures: [] } : n,
  ),
};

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
  artemisMixed: ARTEMIS_MIXED,
  artemisUnknown: ARTEMIS_UNKNOWN,
  compact: kafkaCluster(1, 30, { down: [3] }),
  dense: KAFKA_100,
  empty: NOTHING_ANSWERED,
} satisfies Record<string, TopologyGraph>;

type Seed = keyof typeof SEEDS | 'loading' | 'error';

/** The system the cluster's own read names, as the real one always does: the figures are headed with its name. */
const SYSTEMS: Record<string, { id: string; name: string }> = {
  artemis: ARTEMIS_SYSTEM,
  kafka: KAFKA_SYSTEM,
  rabbitmq: RABBITMQ_SYSTEM,
};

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
  const graph = seed === 'loading' || seed === 'error' ? undefined : SEEDS[seed];
  const system = SYSTEMS[graph?.system ?? 'artemis'] ?? ARTEMIS_SYSTEM;
  client.setQueryData(keys.detail('c1'), {
    id: 'c1',
    name: 'c1',
    system,
    health: { level: 'OK', notes: [], splitBrain: 'NONE', replicationBehind: false, credentialRejections: [] },
  } as unknown as ClusterDetail);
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
  width = 1280,
) {
  return renderThemed(
    <QueryClientProvider client={client}>
      <FeatureProvider features={[]}>
        <Frame width={contentWidth(width)} height={1600}>
          <RouterProvider router={router} />
        </Frame>
      </FeatureProvider>
    </QueryClientProvider>,
    scheme,
  );
}

const ALPHA = /^alpha\s*Serving\s*Primary/;
const BROKER_1 = /^broker-1\s/;
const KAFKA_B07 = /^kafka-b07\s/;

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
  { name: 'Artemis, a pair with mixed versions', seed: 'artemisMixed', search: '', ready: ALPHA },
  { name: 'Artemis, a node not read yet', seed: 'artemisUnknown', search: '?node=artemis:broker:a2', ready: ALPHA },
  { name: 'compact tiles: thirty brokers', seed: 'compact', search: '', ready: /^kafka-a01\s/ },
  { name: 'cells: a hundred brokers, the troubled racks open', seed: 'dense', search: '', ready: KAFKA_B07 },
  {
    name: 'cells: a hundred brokers, a node chosen in a healthy rack',
    seed: 'dense',
    search: '?node=kafka:broker:3',
    ready: /^kafka-a03\s/,
  },
  { name: 'cells as a table', seed: 'dense', search: '?view=table', ready: null },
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

/* ------------------------------------------------------------------ helpers */

const frame = () => new Promise<void>((resolve) => requestAnimationFrame(() => resolve()));

async function until(condition: () => boolean, what: string, limit = 5000): Promise<void> {
  const started = performance.now();
  while (!condition()) {
    if (performance.now() - started > limit) throw new Error('Timed out waiting for ' + what);
    await frame();
  }
}

const diagram = () => document.querySelector<HTMLElement>('[role="group"][aria-label="Cluster topology"]');
const tiles = () => [...(diagram()?.querySelectorAll<HTMLButtonElement>('button[aria-pressed]') ?? [])];
const statusText = () => [...document.querySelectorAll('[role="status"]')].map((s) => s.textContent).join(' | ');
const nameOf = (tile: HTMLElement) => tile.title.split(',')[0];

interface Rect {
  x: number;
  y: number;
  w: number;
  h: number;
}

const rectOf = (el: HTMLElement): Rect => {
  const r = el.getBoundingClientRect();
  const round = (n: number) => Math.round(n * 100) / 100;
  return { x: round(r.left + scrollX), y: round(r.top + scrollY), w: round(r.width), h: round(r.height) };
};

/** Where every tile and every group is, by the node's name and the group's id. */
function snapshot() {
  const root = diagram()!;
  return {
    tiles: new Map(tiles().map((t) => [nameOf(t), rectOf(t)])),
    groups: new Map([...root.querySelectorAll<HTMLElement>('[data-group]')].map((g) => [g.dataset.group!, rectOf(g)])),
  };
}

const origin = (r: Rect) => r.x + ',' + r.y;

/** The tiles and groups of the first snapshot that are in the second, and not where they were. */
function moved(before: ReturnType<typeof snapshot>, after: ReturnType<typeof snapshot>): string[] {
  const out: string[] = [];
  for (const [name, r] of before.tiles) {
    const now = after.tiles.get(name);
    if (now && origin(now) !== origin(r)) out.push('tile ' + name);
  }
  for (const [id, r] of before.groups) {
    const now = after.groups.get(id);
    if (now && origin(now) !== origin(r)) out.push('group ' + id);
  }
  return out;
}

async function settled(client: QueryClient) {
  await settle(() => String(client.isFetching()) + ':' + tiles().length + ':' + document.body.scrollHeight);
}

/** Every group's tiles open, by the diagram's own control. */
async function openAll(total = 100) {
  await userEvent.click(screen.getByRole('button', { name: 'Open all' }));
  await until(() => tiles().length === total, total + ' tiles');
}

describe('Topology keyboard, in a real browser', () => {
  const tile = (name: RegExp) => screen.getByRole('button', { name });

  it('is one tab stop, moves between tiles with the arrows, Home and End, and goes up and down by position', async () => {
    mount('artemis', '', 'light');
    await screen.findByRole('button', { name: ALPHA });
    await waitFor(() => expect(tile(ALPHA).tabIndex).toBe(0));
    expect(tiles().filter((b) => b.tabIndex === 0)).toHaveLength(1);

    tile(ALPHA).focus();
    await userEvent.keyboard('{ArrowDown}');
    expect(tile(/^alpha-backup\s/)).toHaveFocus();
    await userEvent.keyboard('{ArrowUp}');
    expect(tile(ALPHA)).toHaveFocus();
    await userEvent.keyboard('{ArrowRight}');
    expect(tile(/^alpha-backup\s/)).toHaveFocus();
    await userEvent.keyboard('{ArrowLeft}');
    expect(tile(ALPHA)).toHaveFocus();
    await userEvent.keyboard('{End}');
    expect(tile(/^bravo-backup\s/)).toHaveFocus();
    await userEvent.keyboard('{Home}');
    expect(tile(ALPHA)).toHaveFocus();
  });

  it('reaches every node of the open groups and none of a collapsed one until it is opened', async () => {
    mount('dense', '', 'light');
    await screen.findAllByRole('button', { name: KAFKA_B07 });
    expect(tiles().length).toBe(40);
    expect(screen.queryByRole('button', { name: /^kafka-a01\s/ })).toBeNull();
    await userEvent.click(screen.getByRole('button', { name: 'Show 20 nodes in Rack az-a' }));
    await screen.findByRole('button', { name: /^kafka-a01\s/ });
    expect(screen.getByRole('button', { name: 'Collapse Rack az-a' })).toHaveAttribute('aria-expanded', 'true');
  });

  it('keeps every tile at least 24 px square, in every tier', async () => {
    mount('dense', '', 'dark');
    await screen.findAllByRole('button', { name: KAFKA_B07 });
    await openAll();
    for (const b of tiles()) {
      const r = b.getBoundingClientRect();
      expect(r.width).toBeGreaterThanOrEqual(24);
      expect(r.height).toBeGreaterThanOrEqual(24);
    }
  });

  it('chooses with Enter into the address and the panel, and Escape closes it and returns focus to the tile', async () => {
    const router = page('');
    mount('artemis', '', 'light', router);
    await screen.findByRole('button', { name: ALPHA });
    tile(/^alpha-backup\s/).focus();
    await userEvent.keyboard('{Enter}');
    await waitFor(() => expect(router.state.location.search).toEqual({ node: 'artemis:broker:a2' }));
    const panel = await screen.findByRole('region', { name: 'alpha-backup' });
    await waitFor(() => expect(panel).toHaveFocus());
    expect(tile(/^alpha-backup\s/)).toHaveAttribute('aria-pressed', 'true');
    await userEvent.keyboard('{Escape}');
    await waitFor(() => expect(router.state.location.search).toEqual({}));
    expect(tile(/^alpha-backup\s/)).toHaveFocus();
  });

  it('shows a visible focus ring on a tile reached by keyboard', async () => {
    mount('artemis', '', 'light');
    await screen.findByRole('button', { name: ALPHA });
    for (let i = 0; i < 12 && !tiles().includes(document.activeElement as HTMLButtonElement); i += 1) {
      await userEvent.tab();
    }
    const focused = document.activeElement as HTMLElement;
    expect(tiles()).toContain(focused);
    expect(getComputedStyle(focused).outlineStyle).not.toBe('none');
    expect(parseFloat(getComputedStyle(focused).outlineWidth)).toBeGreaterThan(0);
  });
});

/** Every group keeps a place for its links once the cluster has one, so a link in trouble appearing moves nothing. */
const IN_STEP = edge({ from: 'kafka:broker:1', to: 'kafka:broker:2', kind: 'co-replication', words: 'in sync' });
const WITH_A_LINK: TopologyGraph = { ...KAFKA_100, edges: [IN_STEP] };

describe('Topology group headers, in a real browser', () => {
  it.each([
    ['artemis', 1280],
    ['dense', 1280],
    ['dense', 1440],
    ['dense', 1920],
  ] as const)('cuts no count of a %s group at %i px', async (seed, width) => {
    const client = seeded(seed);
    mount(seed, '', 'light', page(''), client, width);
    await screen.findByRole('group', { name: 'Cluster topology' });
    await settled(client);
    const groups = [...diagram()!.querySelectorAll<HTMLElement>('[data-group]')];
    expect(groups.length).toBeGreaterThan(0);
    for (const group of groups) {
      // The counts are one line closing the title or under it; either way they are whole, a fault count above all.
      const counts = within(group).getByText(/\d+ (serving|running|down|caught up|not linked)/).parentElement!;
      expect(counts.scrollWidth, 'counts of ' + group.dataset.group).toBeLessThanOrEqual(counts.clientWidth + 1);
    }
  });
});

describe('Topology does not move, in a real browser', () => {
  it('moves no tile or group when a refresh changes figures and words, turns a collapsed group troubled and lists a link in trouble', async () => {
    const client = seeded('dense');
    client.setQueryData(keys.topologyGraph('c1'), WITH_A_LINK);
    mount('dense', '', 'light', page(''), client);
    await screen.findAllByRole('button', { name: KAFKA_B07 });
    await settled(client);
    const before = snapshot();
    expect(before.tiles.size).toBe(40);

    const changed: TopologyGraph = {
      ...KAFKA_100,
      complete: false,
      incompleteReason: '3 brokers did not answer',
      notes: ['A note that was not there'],
      omittedEdges: 12,
      groups: KAFKA_100.groups.map((g) =>
        g.id === 'rack:az-a'
          ? { ...g, tone: 'danger', words: '1 broker down' }
          : g.id === 'rack:az-b'
            ? { ...g, words: 'A new sentence for this rack' }
            : g,
      ),
      nodes: KAFKA_100.nodes.map((n, i) => {
        if (n.name === 'kafka-a05') return { ...n, tone: 'danger', state: 'Not reached', reason: 'Connection refused' };
        if (i % 3 === 0)
          return {
            ...n,
            state: n.state + ' (just now)',
            measures: n.measures.map((m) => ({ ...m, value: m.value == null ? m.value : m.value * 0.5 })),
          };
        return n;
      }),
      edges: [
        IN_STEP,
        edge({
          from: 'kafka:broker:21',
          to: 'kafka:broker:22',
          kind: 'partition',
          tone: 'danger',
          broken: true,
          words: 'offline partitions between these two brokers, none can lead',
        }),
        edge({ from: 'kafka:broker:41', to: 'kafka:broker:42', kind: 'partition', tone: 'warn', words: 'out of sync' }),
      ],
    };
    client.setQueryData(keys.topologyGraph('c1'), changed);
    // The attention list names what the incomplete read could not cover.
    await screen.findByText('3 brokers did not answer');
    await settled(client);

    const after = snapshot();
    expect(after.tiles.size).toBe(40);
    expect(moved(before, after)).toEqual([]);
    // The collapsed group says it is troubled in its header and stays collapsed.
    const rackA = document.querySelector('[data-group="rack:az-a"]')!;
    expect(rackA).toHaveAttribute('data-tone', 'danger');
    expect(within(rackA as HTMLElement).getByRole('button', { name: 'Show 20 nodes in Rack az-a' })).toHaveAttribute(
      'aria-expanded',
      'false',
    );
    expect(within(rackA as HTMLElement).getByText('1 broker down')).toBeInTheDocument();
    expect(
      screen.getByText('kafka-b01 and kafka-b02: offline partitions between these two brokers, none can lead, broken'),
    ).toBeInTheDocument();
  });

  it('moves only the tiles after a node that joins its group, and says so', async () => {
    const base = kafkaCluster(2, 19);
    const client = seeded('dense');
    client.setQueryData(keys.topologyGraph('c1'), base);
    mount('dense', '', 'light', page(''), client);
    await screen.findByRole('button', { name: 'Open all' });
    await openAll(38);
    await settled(client);
    const before = snapshot();

    // A broker named between kafka-a03 and kafka-a04 joins rack a, which has a free place in its last row.
    const joiner = { ...base.nodes[0], id: 'kafka:broker:2.5', name: 'kafka-a03x' };
    client.setQueryData(keys.topologyGraph('c1'), { ...base, nodes: [...base.nodes, joiner] });
    await until(() => tiles().some((t) => nameOf(t) === 'kafka-a03x'), 'the joining tile');
    expect(screen.getAllByRole('status').some((s) => s.textContent?.includes('kafka-a03x appeared'))).toBe(true);
    await settled(client);
    const after = snapshot();
    const shifted = moved(before, after);
    // Every tile before the joiner in id order stays; the shifted ones are all in rack a, after it.
    expect(shifted.length).toBeGreaterThan(0);
    for (const m of shifted) {
      const name = m.replace('tile ', '');
      expect(m.startsWith('tile ')).toBe(true);
      expect(name.startsWith('kafka-a')).toBe(true);
      expect(name > 'kafka-a02').toBe(true);
    }
    for (const g of before.groups.keys()) expect(shifted).not.toContain('group ' + g);
  });

  it('moves the groups below down by one row when a rack of 20 gains its 21st node, and nothing beside or above it', async () => {
    // Racks of 20, 20 and 10: 50 nodes, which stay compact tiles at 51.
    const full = kafkaCluster(3, 20);
    const base = { ...full, nodes: full.nodes.filter((n) => Number(n.id.split(':')[2]) <= 50) };
    const client = seeded('dense');
    client.setQueryData(keys.topologyGraph('c1'), base);
    mount('dense', '', 'light', page(''), client);
    await screen.findByRole('button', { name: 'Open all' });
    await openAll(50);
    await settled(client);
    const before = snapshot();
    const rackA = before.groups.get('rack:az-a')!;

    // The joiner sorts first in rack a, so every tile of the rack takes the place of the one before it.
    const joiner = { ...base.nodes[0], id: 'kafka:broker:00', name: 'kafka-a00' };
    client.setQueryData(keys.topologyGraph('c1'), { ...base, nodes: [...base.nodes, joiner] });
    await until(() => tiles().some((t) => nameOf(t) === 'kafka-a00'), 'the joining tile');
    await settled(client);
    const after = snapshot();

    const grew = after.groups.get('rack:az-a')!.h - rackA.h;
    expect(grew).toBeGreaterThan(0);
    for (const [id, was] of before.groups) {
      const now = after.groups.get(id)!;
      if (id === 'rack:az-a' || was.y <= rackA.y) expect(origin(now), 'group ' + id).toBe(origin(was));
      else {
        // Below it: the same place across, one row of the rack further down.
        expect(now.x, 'group ' + id).toBe(was.x);
        expect(now.y - was.y, 'group ' + id).toBeCloseTo(grew, 1);
      }
    }
    for (const [name, was] of before.tiles) {
      const now = after.tiles.get(name)!;
      const inRackA = name.startsWith('kafka-a');
      const above = was.y < rackA.y;
      if (above || (!inRackA && was.y <= rackA.y + rackA.h && was.y < rackA.y + rackA.h && was.x !== rackA.x)) {
        expect(origin(now), 'tile ' + name).toBe(origin(was));
      }
    }
  });

  it('moves only the tiles after a node that leaves its group', async () => {
    const base = kafkaCluster(2, 20);
    const client = seeded('dense');
    client.setQueryData(keys.topologyGraph('c1'), base);
    mount('dense', '', 'light', page(''), client);
    await screen.findByRole('button', { name: 'Open all' });
    await openAll(40);
    await settled(client);
    const before = snapshot();
    client.setQueryData(keys.topologyGraph('c1'), { ...base, nodes: base.nodes.filter((n) => n.name !== 'kafka-a05') });
    await until(() => !tiles().some((t) => nameOf(t) === 'kafka-a05'), 'the tile to go');
    await settled(client);
    const shifted = moved(before, snapshot());
    expect(shifted.length).toBeGreaterThan(0);
    for (const m of shifted) {
      expect(m.startsWith('tile kafka-a')).toBe(true);
      expect(m.replace('tile ', '') > 'kafka-a05').toBe(true);
    }
  });

  it('keeps tiles and the tier while the count hovers at 24 and 25, and lightens at 20', async () => {
    const client = seeded('dense');
    client.setQueryData(keys.topologyGraph('c1'), kafkaCluster(1, 24));
    mount('dense', '', 'light', page(''), client);
    await screen.findAllByRole('button', { name: /^kafka-a01\s/ });
    const tier = () => diagram()!.getAttribute('data-tier');
    expect(tier()).toBe('full');
    for (const [count, expected] of [
      [25, 'compact'],
      [24, 'compact'],
      [21, 'compact'],
      [20, 'full'],
      [24, 'full'],
    ] as const) {
      client.setQueryData(keys.topologyGraph('c1'), kafkaCluster(1, count));
      await until(() => tiles().length === count, count + ' tiles');
      expect(tier()).toBe(expected);
      if (count === 25) expect(statusText()).toContain('Tiles are now compact: 25 nodes');
      if (count === 20) expect(statusText()).toContain('Tiles are full again: 20 nodes');
    }
  });
});

/**
 * The budgets are the ceilings of ADR-0268, measured without instrumentation. CI runs this file under coverage on a
 * shared runner, which slows every step, so the test fails only above this many times a time ceiling; the element count
 * is the machine-independent gate and is asserted as it is. Each interaction is timed `ROUNDS` times and its fastest
 * counts: another test file running beside this one can only add to a time, never take from it.
 */
const SLACK = 3;
const ROUNDS = 3;

describe('Topology budgets at 100 nodes, in a real browser', () => {
  it('is ready, selects, opens and closes and scrolls within the budgets of ADR-0268', async () => {
    const client = seeded('dense');
    const long: number[] = [];
    const observer = new PerformanceObserver((list) => long.push(...list.getEntries().map((e) => e.duration)));
    const started = performance.now();
    mount('dense', '', 'light', page(''), client);
    await until(() => tiles().length > 0, 'the first tiles');
    await frame();
    const ready = performance.now() - started;

    // Selecting a node: from the press until the panel names it and its tile says it is chosen. A new node each time.
    let selection = Infinity;
    for (const name of ['kafka-b07', 'kafka-b08', 'kafka-b09'].slice(0, ROUNDS)) {
      const target = tiles().find((t) => nameOf(t) === name)!;
      const pressed = performance.now();
      target.click();
      await until(
        () =>
          document.querySelector('aside h2')?.textContent === name && target.getAttribute('aria-pressed') === 'true',
        'the panel',
      );
      await frame();
      selection = Math.min(selection, performance.now() - pressed);
    }

    // Opening and closing a group of 20.
    const toggleName = 'Show 20 nodes in Rack az-a';
    let open = Infinity;
    let close = Infinity;
    for (let round = 0; round < ROUNDS; round += 1) {
      const opened = performance.now();
      screen.getByRole('button', { name: toggleName }).click();
      await until(() => tiles().length === 60, 'rack a open');
      await frame();
      open = Math.min(open, performance.now() - opened);
      const closed = performance.now();
      screen.getByRole('button', { name: 'Collapse Rack az-a' }).click();
      await until(() => tiles().length === 40, 'rack a closed');
      await frame();
      close = Math.min(close, performance.now() - closed);
    }

    // Every group open: the most elements the diagram holds, and a scroll through all of it.
    await openAll();
    const elements = diagram()!.querySelectorAll('*').length;
    observer.observe({ type: 'longtask', buffered: false });
    const height = document.documentElement.scrollHeight;
    const steps = 40;
    for (let i = 0; i <= steps; i += 1) {
      window.scrollTo(0, (height * i) / steps);
      await frame();
    }
    await frame();
    observer.disconnect();
    window.scrollTo(0, 0);

    console.info(
      'topology budgets at 100 nodes: ready ' +
        Math.round(ready) +
        ' ms (budget 400), selection ' +
        Math.round(selection) +
        ' ms (100), open a group of 20 ' +
        Math.round(open) +
        ' ms (100), close it ' +
        Math.round(close) +
        ' ms (100), elements with every group open ' +
        elements +
        ' (1500), long tasks while scrolling ' +
        long.length +
        (long.length > 0 ? ' (' + long.map((d) => Math.round(d)).join(', ') + ' ms)' : '') +
        ' (none over 50 ms)',
    );
    expect(ready).toBeLessThanOrEqual(400 * SLACK);
    expect(selection).toBeLessThanOrEqual(100 * SLACK);
    expect(open).toBeLessThanOrEqual(100 * SLACK);
    expect(close).toBeLessThanOrEqual(100 * SLACK);
    expect(elements).toBeLessThanOrEqual(1500);
    expect(long.filter((d) => d > 50 * SLACK)).toEqual([]);
  });
});
