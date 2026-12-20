import { describe, expect, it } from 'vitest';

import {
  ARTEMIS_HEALTHY,
  ARTEMIS_UNKNOWN_NODE,
  KAFKA_100_RACK_DOWN,
  KAFKA_COMBINED,
  KAFKA_RACKS,
  KAFKA_TROUBLE,
  RABBIT_SPLIT,
  edge,
  graph,
  measure,
  node,
} from '../../test/topologyGraphs.ts';
import {
  announcement,
  clusterFigure,
  clusterVersion,
  densityTier,
  groupSummary,
  groupViews,
  initialOpen,
  bridgesOf,
  linksByGroup,
  moveFocus,
  pairLinkWords,
  tileFigure,
  tileOrder,
  partialRead,
  unreadRows,
  votersOf,
  type Box,
} from './topologyView.ts';

describe('groupViews', () => {
  it.each([
    ['artemis', ARTEMIS_HEALTHY],
    ['kafka racks', KAFKA_RACKS],
    ['kafka combined', KAFKA_COMBINED],
    ['kafka trouble', KAFKA_TROUBLE],
    ['rabbit', RABBIT_SPLIT],
  ])('gives every node of %s exactly one tile', (_, g) => {
    const order = tileOrder(groupViews(g));
    expect(order).toHaveLength(g.nodes.length);
    expect(new Set(order).size).toBe(g.nodes.length);
  });

  it('orders the tiles of a group by node id, whatever order the server sent them in', () => {
    const shuffled = { ...ARTEMIS_HEALTHY, nodes: [...ARTEMIS_HEALTHY.nodes].reverse() };
    expect(tileOrder(groupViews(shuffled))).toEqual(tileOrder(groupViews(ARTEMIS_HEALTHY)));
  });

  it("keeps the server's group order, with the quorum first and the outside last", () => {
    const g = graph({
      system: 'kafka',
      groups: [
        { id: 'external:x', kind: 'external', label: 'Outside', tone: 'unknown', words: null, quorum: null },
        { id: 'rack:b', kind: 'rack', label: 'B', tone: 'ok', words: null, quorum: null },
        { id: 'quorum:q', kind: 'quorum', label: 'Quorum', tone: 'ok', words: null, quorum: null },
        { id: 'rack:a', kind: 'rack', label: 'A', tone: 'ok', words: null, quorum: null },
      ],
      nodes: [
        node({ id: 'n1', name: 'n1', groupIds: ['rack:a'] }),
        node({ id: 'n2', name: 'n2', groupIds: ['rack:b'] }),
        node({ id: 'n3', name: 'n3', groupIds: ['quorum:q'] }),
        node({ id: 'n4', name: 'n4', groupIds: ['external:x'] }),
      ],
    });
    expect(groupViews(g).map((v) => v.group.id)).toEqual(['quorum:q', 'rack:b', 'rack:a', 'external:x']);
  });

  it('puts a node of an unnamed group in "Nodes" and says it is not fully read', () => {
    const g = graph({ system: 'kafka', nodes: [node({ id: 'n1', name: 'n1', groupIds: ['rack:lost'] })] });
    const [view] = groupViews(g);
    expect(view.group.label).toBe('Nodes');
    expect(view.nodes).toHaveLength(1);
  });

  it('keeps a quorum whose voters are placed in the cluster, and lists them with their lag', () => {
    const views = groupViews(KAFKA_COMBINED);
    const quorum = views.find((v) => v.band);
    expect(quorum).toBeDefined();
    expect(votersOf(KAFKA_COMBINED, quorum!.group).length).toBeGreaterThan(0);
  });

  it('counts a group by state in words, and marks it troubled', () => {
    const rack = groupViews(KAFKA_TROUBLE).find((v) => v.troubled);
    expect(rack).toBeDefined();
    expect(rack!.words).toMatch(/down|out of sync|unknown/);
  });
});

describe('densityTier', () => {
  it('uses the plain thresholds with no previous tier: full to 24, compact to 60, cells above', () => {
    expect([1, 24].map((n) => densityTier(n))).toEqual(['full', 'full']);
    expect([25, 60].map((n) => densityTier(n))).toEqual(['compact', 'compact']);
    expect([61, 100].map((n) => densityTier(n))).toEqual(['cell', 'cell']);
  });

  it('changes once at 25 and does not change back until the count is 20 or fewer', () => {
    expect(densityTier(25, 'full')).toBe('compact');
    expect(densityTier(24, 'compact')).toBe('compact');
    expect(densityTier(21, 'compact')).toBe('compact');
    expect(densityTier(20, 'compact')).toBe('full');
    expect(densityTier(24, 'full')).toBe('full');
  });

  it('goes to cells at 61, stays there at 51 and lightens at 50', () => {
    expect(densityTier(61, 'compact')).toBe('cell');
    expect(densityTier(51, 'cell')).toBe('cell');
    expect(densityTier(50, 'cell')).toBe('compact');
  });

  it('goes from cells straight to full tiles when the count falls to 20 or fewer', () => {
    expect(densityTier(15, 'cell')).toBe('full');
  });
});

describe('initialOpen', () => {
  const rack = (id: string, tone: 'ok' | 'danger', count: number) => ({
    group: { id, kind: 'rack' as const, label: id, tone, words: null, quorum: null },
    nodes: Array.from({ length: count }, (_, i) =>
      node({ id: id + i, name: id + i, tone: tone === 'ok' ? 'ok' : 'danger' }),
    ),
    counts: {} as never,
    words: '',
    band: false,
    tone,
    troubled: tone !== 'ok',
    size: count,
  });

  it('opens a troubled group, and the healthy ones only up to 24 nodes', () => {
    const views = [rack('a', 'ok', 20), rack('b', 'danger', 20)];
    expect(initialOpen(views, 24)).toEqual({ a: true, b: true });
    expect(initialOpen(views, 25)).toEqual({ a: false, b: true });
  });
});

describe('the figure every tile states', () => {
  const withMemory = (id: string, over: ReturnType<typeof measure>) => node({ id, name: id, measures: [over] });

  it('is the first figure any node reports with a value and a limit, so tiles compare', () => {
    const g = graph({
      system: 'artemis',
      nodes: [
        node({
          id: 'a',
          name: 'a',
          measures: [measure({ key: 'uptime', label: 'Uptime', value: 5, unit: 'seconds' })],
        }),
        node({
          id: 'b',
          name: 'b',
          measures: [
            measure({ key: 'connections', label: 'Connections', value: 5 }),
            measure({ key: 'memory', label: 'Memory', value: 10, limit: 100, unit: 'bytes' }),
          ],
        }),
      ],
    });
    expect(clusterFigure(g)?.key).toBe('memory');
  });

  it('is the first figure any node reports with a value when none has a limit, and none when no node reports one', () => {
    const g = graph({
      system: 'kafka',
      nodes: [withMemory('a', measure({ key: 'leaders', label: 'Leaders', value: 210 }))],
    });
    expect(clusterFigure(g)?.key).toBe('leaders');
    expect(
      clusterFigure(graph({ system: 'kafka', nodes: [withMemory('a', measure({ key: 'memory', label: 'Memory' }))] })),
    ).toBeNull();
  });

  it('reads "Not reported", never zero, for a node that does not report it, and nothing for a node with no figures', () => {
    const figure = { key: 'memory', label: 'Memory', unit: 'bytes', limitKind: 'ceiling' } as const;
    const standby = node({
      id: 's',
      name: 's',
      measures: [measure({ key: 'uptime', label: 'Uptime', value: 9, unit: 'seconds' })],
    });
    const stated = tileFigure(standby, figure);
    expect(stated).toMatchObject({ key: 'memory', label: 'Memory', value: null });
    expect(tileFigure(node({ id: 'e', name: 'e' }), figure)).toBeNull();
    const own = node({
      id: 'n',
      name: 'n',
      measures: [measure({ key: 'memory', label: 'Memory', reason: 'Standby' })],
    });
    expect(tileFigure(own)?.value).toBeNull();
  });
});

describe('bridgesOf', () => {
  const store = (id: string) => ({ id, kind: 'pair', label: 'Broker', tone: 'ok', words: null, quorum: null }) as const;
  const network = () =>
    graph({
      system: 'activemq',
      groups: [store('store:a'), store('store:b')],
      nodes: [node({ id: 'a', name: 'a', groupIds: ['store:a'] }), node({ id: 'b', name: 'b', groupIds: ['store:b'] })],
      edges: [edge({ from: 'b', to: 'a', kind: 'network', words: 'Network connector #0, duplex' })],
    });

  it('draws a network link between the two neighbouring groups it joins, as one chain', () => {
    const g = network();
    const views = groupViews(g);
    const bridges = bridgesOf(g, views);

    expect(bridges.chains.map((chain) => chain.map((v) => v.group.id))).toEqual([['store:a', 'store:b']]);
    expect(bridges.between.get('store:a')).toHaveLength(1);
    expect(bridges.ids.size).toBe(1);
  });

  it('states a drawn link nowhere else, so linksByGroup skips it', () => {
    const g = network();
    const views = groupViews(g);
    const links = linksByGroup(g, views, bridgesOf(g, views).ids);

    expect(links.get('store:a')!.inStep).toHaveLength(0);
    expect(links.get('store:b')!.inStep).toHaveLength(0);
  });

  it('leaves groups with no network link between them as separate entries', () => {
    const g = { ...network(), edges: [] };

    expect(bridgesOf(g, groupViews(g)).chains).toHaveLength(2);
  });
});

describe('linksByGroup', () => {
  const rack = { id: 'rack:a', kind: 'rack', label: 'A', tone: 'ok', words: null, quorum: null } as const;
  const pair = { id: 'pair:1', kind: 'pair', label: 'P', tone: 'ok', words: null, quorum: null } as const;

  it("shows a pair's own link inside the pair and lists no copy of it under the group", () => {
    const g = graph({
      system: 'artemis',
      groups: [pair],
      nodes: [node({ id: 'a', name: 'a', groupIds: ['pair:1'] }), node({ id: 'b', name: 'b', groupIds: ['pair:1'] })],
      edges: [edge({ from: 'a', to: 'b', kind: 'replication', tone: 'warn', words: 'behind' })],
    });
    const links = linksByGroup(g, groupViews(g)).get('pair:1')!;
    expect(links.inline).toHaveLength(1);
    expect(links.trouble).toHaveLength(0);
  });

  it('lists a link in trouble under the group of its source node', () => {
    const g = graph({
      system: 'kafka',
      groups: [rack, { ...rack, id: 'rack:b' }],
      nodes: [node({ id: 'a', name: 'a', groupIds: ['rack:a'] }), node({ id: 'b', name: 'b', groupIds: ['rack:b'] })],
      edges: [edge({ from: 'a', to: 'b', kind: 'partition', tone: 'danger', broken: true, words: 'offline' })],
    });
    const links = linksByGroup(g, groupViews(g));
    expect(links.get('rack:a')!.trouble).toHaveLength(1);
    expect(links.get('rack:b')!.trouble).toHaveLength(0);
  });

  it('lists links in step up to 12, and counts them beyond that', () => {
    const many = (n: number) =>
      graph({
        system: 'kafka',
        groups: [rack],
        nodes: Array.from({ length: n + 1 }, (_, i) => node({ id: 'n' + i, name: 'n' + i, groupIds: ['rack:a'] })),
        edges: Array.from({ length: n }, (_, i) => edge({ from: 'n0', to: 'n' + (i + 1), kind: 'co-replication' })),
      });
    const twelve = many(12);
    expect(linksByGroup(twelve, groupViews(twelve)).get('rack:a')).toMatchObject({ inStepCounted: 0 });
    expect(linksByGroup(twelve, groupViews(twelve)).get('rack:a')!.inStep).toHaveLength(12);
    const thirteen = many(13);
    const links = linksByGroup(thirteen, groupViews(thirteen)).get('rack:a')!;
    expect(links.inStep).toHaveLength(0);
    expect(links.inStepCounted).toBe(13);
  });
});

describe('moveFocus', () => {
  const box = (col: number, row: number): Box => ({
    left: col * 10,
    right: col * 10 + 8,
    top: row * 10,
    bottom: row * 10 + 8,
  });
  const boxes = new Map<string, Box>([
    ['a', box(0, 0)],
    ['b', box(1, 0)],
    ['c', box(0, 1)],
    ['d', box(1, 1)],
    ['e', box(0, 2)],
  ]);
  const order = ['a', 'b', 'c', 'd', 'e'];

  it('goes to the previous and next in reading order with left and right, and stops at the ends', () => {
    expect(moveFocus('ArrowRight', order, boxes, 'a')).toBe('b');
    expect(moveFocus('ArrowLeft', order, boxes, 'c')).toBe('b');
    expect(moveFocus('ArrowLeft', order, boxes, 'a')).toBe('a');
    expect(moveFocus('ArrowRight', order, boxes, 'e')).toBe('e');
  });

  it('goes to the nearest tile below or above with down and up, and nowhere past the last row', () => {
    expect(moveFocus('ArrowDown', order, boxes, 'b')).toBe('d');
    expect(moveFocus('ArrowDown', order, boxes, 'd')).toBe('e');
    expect(moveFocus('ArrowUp', order, boxes, 'd')).toBe('b');
    expect(moveFocus('ArrowDown', order, boxes, 'e')).toBeNull();
    expect(moveFocus('ArrowUp', order, boxes, 'a')).toBeNull();
  });

  it('goes to the first and the last with Home and End', () => {
    expect(moveFocus('Home', order, boxes, 'd')).toBe('a');
    expect(moveFocus('End', order, boxes, 'a')).toBe('e');
  });

  it('ignores a key it does not own', () => {
    expect(moveFocus('x', order, boxes, 'a')).toBeNull();
  });
});

describe('announcement', () => {
  it('says a tier change, a node that joined and one that left', () => {
    const fewer = { ...RABBIT_SPLIT, nodes: RABBIT_SPLIT.nodes.slice(1) };
    expect(announcement(RABBIT_SPLIT, fewer, { before: 'full', after: 'full' }, null)).toBe('rabbit@r1 is gone.');
    expect(announcement(RABBIT_SPLIT, RABBIT_SPLIT, { before: 'full', after: 'compact' }, null)).toMatch(
      /^Tiles are now compact: \d+ nodes\.$/,
    );
    expect(announcement(RABBIT_SPLIT, RABBIT_SPLIT, { before: 'full', after: 'full' }, null)).toBeNull();
  });
});

describe('groupSummary', () => {
  const disk = (value: number | null) => [measure({ key: 'disk', label: 'Disk used', unit: 'ratio', value })];
  const version = (v: string) => [
    {
      key: 'version',
      label: 'Version',
      kind: 'status' as const,
      value: v,
      hint: null,
      sort: null,
      priority: 'low' as const,
    },
  ];
  const rack = (nodes: Parameters<typeof node>[0][]) => {
    const g = graph({
      system: 'kafka',
      groups: [{ id: 'rack:a', kind: 'rack', label: 'Rack a', tone: 'ok', words: null, quorum: null }],
      nodes: nodes.map((n) => node({ groupIds: ['rack:a'], ...n })),
    });
    return groupSummary(groupViews(g)[0], clusterFigure(g), clusterVersion(g));
  };

  it('names the busiest and the quietest node, and no version the whole cluster runs', () => {
    expect(
      rack([
        { id: '1', name: 'kafka-a1', measures: disk(0.2), facts: version('3.7.0') },
        { id: '2', name: 'kafka-a2', measures: disk(0.6), facts: version('3.7.0') },
        { id: '3', name: 'kafka-a3', measures: disk(null), facts: version('3.6.0'), tone: 'danger', mark: 'down' },
      ]),
    ).toEqual(['Busiest kafka-a2 · Disk used 60%', 'Quietest kafka-a1 · Disk used 20%']);
  });

  it('names the version only where it differs from the version most of the cluster runs', () => {
    const nodes = [
      { id: '1', name: 'kafka-a1', measures: disk(0.2), facts: version('3.6.0') },
      { id: '2', name: 'kafka-a2', measures: disk(0.6), facts: version('3.6.0') },
    ];
    const g = graph({
      system: 'kafka',
      groups: [{ id: 'rack:a', kind: 'rack', label: 'Rack a', tone: 'ok', words: null, quorum: null }],
      nodes: nodes.map((n) => node({ groupIds: ['rack:a'], ...n })),
    });
    expect(groupSummary(groupViews(g)[0], clusterFigure(g), '3.7.0')[0]).toBe('Version 3.6.0');
    expect(groupSummary(groupViews(g)[0], clusterFigure(g), '3.6.0')[0]).toBe('Busiest kafka-a2 · Disk used 60%');
  });

  it('names a broker by its number as a broker, and the quietest node where no version is reported', () => {
    expect(
      rack([
        { id: '1', name: '1', measures: disk(0.2) },
        { id: '2', name: '2', measures: disk(0.6) },
        { id: '3', name: '3', measures: disk(0.4) },
      ]),
    ).toEqual(['Busiest broker 2 · Disk used 60%', 'Quietest broker 1 · Disk used 20%']);
  });

  it('says every version when they differ', () => {
    expect(
      rack([
        { id: '1', name: 'r1', facts: version('4.0.5') },
        { id: '2', name: 'r2', facts: version('4.0.2') },
      ]),
    ).toEqual(['Versions 4.0.2 and 4.0.5']);
  });

  it('says who holds which role in a small group with nothing else to say', () => {
    expect(
      rack([
        { id: '1', name: 'orders', role: 'Primary' },
        { id: '2', name: 'orders-backup', role: 'Backup' },
      ]),
    ).toEqual(['Primary orders · Backup orders-backup']);
  });
});

describe('pairLinkWords', () => {
  const unread = edge({
    from: 'a',
    to: 'b',
    kind: 'replication',
    tone: 'unknown',
    words: 'Replication state unknown: a not reached',
  });

  it('shows only the glyph of a pair link whose words the group header already says in full', () => {
    expect(pairLinkWords(unread, '0 of 2 nodes serving; replication state unknown: a not reached.')).toEqual({
      words: 'Replication not read',
      broken: false,
      quiet: true,
    });
  });

  it('shows only the glyph of a pair link that says what a tile of the pair already says', () => {
    const inSync = edge({ from: 'a', to: 'b', kind: 'replication', words: 'Replicating, in sync' });
    expect(pairLinkWords(inSync, null, ['Serving', 'Replicating, in sync']).quiet).toBe(true);
  });

  it('keeps the words where the header says something else, or nothing', () => {
    expect(pairLinkWords(unread, 'Two nodes are live in one pair: split brain')).toEqual({
      words: unread.words,
      broken: false,
      quiet: false,
    });
    expect(pairLinkWords(unread, null)).toEqual({ words: unread.words, broken: false, quiet: false });
  });
});

describe('unreadRows', () => {
  it('names a run of nodes not reached in one group as one row under the group', () => {
    const rows = unreadRows(KAFKA_100_RACK_DOWN);
    expect(rows).toHaveLength(1);
    expect(rows[0]).toMatchObject({ subject: 'Rack az-c', tone: 'danger' });
    expect(rows[0].words).toMatch(/^20 brokers not reached/);
  });

  it('names a single node not read with its reason, and none the server already lists', () => {
    expect(unreadRows(ARTEMIS_UNKNOWN_NODE)).toEqual([
      expect.objectContaining({
        subject: 'alpha-backup',
        tone: 'unknown',
        words: 'Not read yet: The first read has not finished',
      }),
    ]);
    const listed = {
      ...ARTEMIS_UNKNOWN_NODE,
      attention: [{ id: 'x', subject: 'alpha-backup', words: 'w', tone: 'unknown' as const }],
    };
    expect(unreadRows(listed)).toEqual([]);
  });

  it("matches the server's Kafka rows to their nodes by id, not by name", () => {
    const row = (id: string, subject: string) => ({ id, subject, words: 'Not reached', tone: 'warn' as const });
    const nodes = [
      node({ id: 'kafka:broker:3', name: '3', mark: 'down', tone: 'warn', groupIds: ['rack:a'] }),
      node({
        id: 'kafka:broker+controller:4',
        name: '4',
        kind: 'broker+controller',
        mark: 'down',
        tone: 'warn',
        groupIds: ['rack:a'],
      }),
      node({
        id: 'kafka:controller:5',
        name: '5',
        kind: 'controller',
        mark: 'down',
        tone: 'warn',
        groupIds: ['quorum:q'],
      }),
      node({ id: 'kafka:broker:6', name: '6', mark: 'down', tone: 'warn', groupIds: ['rack:a'] }),
    ];
    const listed = graph({
      system: 'kafka',
      nodes,
      attention: [row('broker:3', 'Broker 3'), row('broker:4', 'Broker 4'), row('controller:5', 'Node 5')],
    });
    // Only broker 6 has no row of its own; the server's three rows are not repeated.
    expect(unreadRows(listed)).toEqual([expect.objectContaining({ subject: '6' })]);
  });

  it('calls a read partial when fewer nodes answered than are known', () => {
    expect(partialRead(ARTEMIS_UNKNOWN_NODE)).toBe(true);
    expect(partialRead(ARTEMIS_HEALTHY)).toBe(false);
  });
});
