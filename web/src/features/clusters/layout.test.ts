import { describe, expect, it } from 'vitest';

import type { GraphNode, TopologyGraph } from './api.ts';
import { readableView } from './readableView.ts';
import {
  DENSE_NODE_H,
  DENSE_THRESHOLD,
  LABEL_EDGE_LIMIT,
  drawEdges,
  layout,
  NODE_W,
  placeGeometry,
  shapeOf,
} from './layout.ts';
import {
  ARTEMIS_BEHIND,
  ARTEMIS_HEALTHY,
  ARTEMIS_SPLIT,
  KAFKA_COMBINED,
  KAFKA_NOTES,
  KAFKA_RACKS,
  RABBIT_ALARM,
  RABBIT_SPLIT,
  edge,
  graph,
  measure,
  node,
} from '../../test/topologyGraphs.ts';

const slot = (g: TopologyGraph, id: string) => layout(g).slots.get(id)!;
const frames = (g: TopologyGraph) => layout(g).nodes.filter((n) => n.type === 'frame');

describe('layout', () => {
  it('keeps every box where it is when only figures, words and tones change', () => {
    const changed: TopologyGraph = {
      ...KAFKA_RACKS,
      observedAt: '2026-12-01T03:05:00Z',
      nodes: KAFKA_RACKS.nodes.map((n) => ({
        ...n,
        tone: 'warn',
        state: 'Serving, busy',
        measures: n.measures.map((m) => ({ ...m, value: m.value == null ? null : m.value + 7 })),
      })),
    };
    const before = layout(KAFKA_RACKS);
    const after = layout(changed);
    expect([...after.slots]).toEqual([...before.slots]);
    expect(after.columns).toEqual(before.columns);
  });

  it('places the same nodes the same whatever order the server lists them in', () => {
    const reversed = {
      ...KAFKA_RACKS,
      nodes: [...KAFKA_RACKS.nodes].reverse(),
      groups: [...KAFKA_RACKS.groups].reverse(),
    };
    const byId = ([a]: [string, unknown], [b]: [string, unknown]) => a.localeCompare(b);
    expect([...layout(reversed).slots].sort(byId)).toEqual([...layout(KAFKA_RACKS).slots].sort(byId));
  });

  it("stacks a pair in a fixed order by the nodes' names, and draws one frame per pair", () => {
    const primary = slot(ARTEMIS_HEALTHY, 'artemis:broker:a1');
    const backup = slot(ARTEMIS_HEALTHY, 'artemis:broker:a2');
    expect(primary.x).toBe(backup.x);
    expect(primary.y).toBeLessThan(backup.y);
    expect(frames(ARTEMIS_HEALTHY).map((f) => f.id)).toEqual(['frame:pair:NID-A', 'frame:pair:NID-B']);
  });

  it('moves no box in a failover, a lagging backup or a split brain: marks change words and styling, not places', () => {
    const marks = (g: TopologyGraph, a: GraphNode['mark'], b: GraphNode['mark']): TopologyGraph => ({
      ...g,
      nodes: g.nodes.map((n) =>
        n.id === 'artemis:broker:a1' ? { ...n, mark: a } : n.id === 'artemis:broker:a2' ? { ...n, mark: b } : n,
      ),
    });
    const before = [...layout(ARTEMIS_HEALTHY).slots];
    for (const [a, b] of [
      ['standby', 'live'],
      ['live', 'behind'],
      ['split', 'split'],
      ['down', 'unmanaged'],
    ] as const) {
      expect([...layout(marks(ARTEMIS_HEALTHY, a, b)).slots]).toEqual(before);
    }
    expect([...layout(ARTEMIS_SPLIT).slots].map(([id, s]) => [id, s.x, s.y].join())).toEqual(
      [...layout(ARTEMIS_HEALTHY).slots]
        .filter(([id]) => id.endsWith(':a1') || id.endsWith(':a2'))
        .map(([id, s]) => [id, s.x, s.y].join()),
    );
    expect(NODE_W).toBeGreaterThan(0);
  });

  it('moves no box when a failover swaps what the two nodes call themselves as well as which one serves', () => {
    const flipped: TopologyGraph = {
      ...ARTEMIS_HEALTHY,
      nodes: ARTEMIS_HEALTHY.nodes.map((n) => {
        if (n.id === 'artemis:broker:a1')
          return { ...n, role: 'Backup', mark: 'standby' as const, state: 'Standby, in sync' };
        if (n.id === 'artemis:broker:a2')
          return { ...n, role: 'Primary', mark: 'live' as const, state: 'Live, serving' };
        return n;
      }),
    };
    expect([...layout(flipped).slots]).toEqual([...layout(ARTEMIS_HEALTHY).slots]);
    expect(layout(flipped).columns).toEqual(layout(ARTEMIS_HEALTHY).columns);
  });

  it('makes each rack and the quorum a column, and a cluster a row of boxes', () => {
    const rackA = slot(KAFKA_RACKS, 'kafka:broker:1');
    expect(slot(KAFKA_RACKS, 'kafka:broker:2').x).toBe(rackA.x);
    expect(slot(KAFKA_RACKS, 'kafka:broker:3').x).toBeGreaterThan(rackA.x);
    expect(slot(KAFKA_RACKS, 'kafka:controller:9').x).toBeGreaterThan(slot(KAFKA_RACKS, 'kafka:broker:3').x);
    const row = [1, 2, 3].map((i) => slot(RABBIT_ALARM, `rabbitmq:broker:rabbit@r${i}`));
    expect(new Set(row.map((s) => s.y)).size).toBe(1);
    expect(row[0].x).toBeLessThan(row[1].x);
  });

  it('puts outside nodes in a row beneath the cluster, in short boxes, so the diagram is no wider for them', () => {
    const placed = layout(RABBIT_SPLIT);
    const outside = slot(RABBIT_SPLIT, 'ext:eu.example.com:5672');
    const cluster = RABBIT_SPLIT.nodes.filter((x) => x.kind !== 'external').map((x) => slot(RABBIT_SPLIT, x.id));
    expect(outside.tier).toBe(1);
    expect(outside.y).toBeGreaterThan(Math.max(...cluster.map((c) => c.y)) + 1);
    expect(outside.x).toBeLessThan(Math.max(...cluster.map((c) => c.x)) + 1);
    expect(placed.bounds.width).toBe(
      layout({ ...RABBIT_SPLIT, nodes: RABBIT_SPLIT.nodes.filter((x) => x.kind !== 'external'), edges: [] }).bounds
        .width,
    );
    const box = placed.nodes.find((x) => x.id === 'ext:eu.example.com:5672');
    expect(box?.height).toBe(DENSE_NODE_H);
  });

  it('orders the keyboard columns left to right and top to bottom', () => {
    expect(layout(KAFKA_RACKS).columns).toEqual([
      ['kafka:broker:1', 'kafka:broker:2'],
      ['kafka:broker:3'],
      ['kafka:controller:10', 'kafka:controller:11', 'kafka:controller:9'],
    ]);
  });

  it('keeps one geometry for reads of one shape, however their figures and words differ', () => {
    const reread = {
      ...KAFKA_RACKS,
      observedAt: 'later',
      nodes: KAFKA_RACKS.nodes.map((n) => ({ ...n, state: 'Busy', tone: 'warn' as const })),
    };
    expect(shapeOf(reread)).toBe(shapeOf(KAFKA_RACKS));
    expect(placeGeometry(reread)).toEqual(placeGeometry(KAFKA_RACKS));
    expect(shapeOf({ ...KAFKA_RACKS, signature: 'other' })).not.toBe(shapeOf(KAFKA_RACKS));
  });

  it('puts a quorum above the frames as a band that lists its voters, and never frames them', () => {
    const placed = layout(KAFKA_COMBINED);
    const band = placed.nodes.find((n) => n.type === 'quorum')!;
    expect(band.data).toMatchObject({
      voters: [
        { name: 'broker-1' },
        { name: 'broker-2', leader: true },
        { name: 'broker-3', lag: '14 records behind' },
      ],
    });
    expect(placed.nodes.filter((n) => n.type === 'frame').map((n) => n.id)).toEqual(['frame:cluster:brokers']);
    const frame = placed.nodes.find((n) => n.type === 'frame')!;
    expect(frame.position.y).toBeGreaterThanOrEqual(band.position.y + (band.height ?? 0));
    expect(placed.bounds.height).toBeGreaterThan(frame.height ?? 0);
  });

  it('draws no band for a cluster without a quorum group', () => {
    expect(layout(KAFKA_NOTES).nodes.some((n) => n.type === 'quorum')).toBe(false);
  });

  it('keeps a diagram of up to twelve nodes in readable boxes, and reduces them above', () => {
    expect(DENSE_THRESHOLD).toBe(12);
    expect(layout(KAFKA_RACKS).dense).toBe(false);
  });

  it('reduces the boxes above the bound and wraps their columns', () => {
    const many = graph({
      system: 'kafka',
      groups: [{ id: 'rack:a', kind: 'rack', label: 'Rack a', tone: 'ok', words: null, quorum: null }],
      nodes: Array.from({ length: DENSE_THRESHOLD + 1 }, (_, i) =>
        node({ id: `kafka:broker:${i}`, name: `b${String(i).padStart(2, '0')}`, groupIds: ['rack:a'] }),
      ),
    });
    const placed = layout(many);
    expect(placed.dense).toBe(true);
    expect(placed.columns.length).toBeGreaterThan(1);
    expect(layout(KAFKA_RACKS).dense).toBe(false);
  });

  it('puts a node with no known group in a frame of its own', () => {
    const lone = graph({
      system: 'kafka',
      nodes: [node({ id: 'kafka:broker:1', name: 'b1', groupIds: ['rack:gone'] })],
    });
    expect(layout(lone).nodes.map((n) => n.id)).toEqual(['frame:none', 'kafka:broker:1']);
  });
});

describe('drawEdges', () => {
  it("draws a pair's replication down the middle, with an arrowhead, and a broken one dashed", () => {
    const [ok] = drawEdges(ARTEMIS_HEALTHY, layout(ARTEMIS_HEALTHY), null);
    expect(ok).toMatchObject({ sourceHandle: 'b', targetHandle: 't', data: { label: 'replicating' } });
    expect(ok.markerEnd).toBeDefined();
    const [behind] = drawEdges(ARTEMIS_BEHIND, layout(ARTEMIS_BEHIND), null);
    expect(behind.style?.strokeDasharray).toBe('6 4');
    expect(behind.data?.label).toBe(String.fromCodePoint(0x26a0));
    expect(behind.data?.title).toBe('alpha to alpha-backup: not caught up, broken');
  });

  it('joins boxes in different columns side to side, and boxes in one column non-adjacently round the side', () => {
    const edges = drawEdges(KAFKA_RACKS, layout(KAFKA_RACKS), null);
    expect(edges.find((e) => e.id.includes('broker:1|kafka:broker:3'))).toMatchObject({
      sourceHandle: 'r',
      targetHandle: 'l',
    });
    expect(edges.find((e) => e.id.includes('broker:1|kafka:broker:2'))).toMatchObject({
      sourceHandle: 'b',
      targetHandle: 't',
    });
  });

  it('keeps an edge that runs against the columns pointing the way it was sent', () => {
    const [federation] = drawEdges(RABBIT_SPLIT, layout(RABBIT_SPLIT), null).filter((e) =>
      e.id.startsWith('federation'),
    );
    expect(federation.markerEnd).toBeUndefined();
    expect(federation.markerStart).toBeDefined();
  });

  it("labels every edge of a small graph, and past the limit only the ones in trouble and the chosen node's", () => {
    const ids = KAFKA_RACKS.nodes.map((n) => n.id);
    const pairs = ids.flatMap((from, i) => ids.slice(i + 1).map((to) => [from, to] as const));
    const many = {
      ...KAFKA_RACKS,
      edges: pairs
        .slice(0, LABEL_EDGE_LIMIT + 1)
        .map(([from, to], i) =>
          edge({ from, to, kind: 'co-replication', id: `e${i}`, tone: i === 0 ? 'warn' : 'ok', words: 'x', count: i }),
        ),
    };
    const labelled = (chosen: string | null) =>
      drawEdges(many, layout(many), chosen).filter((e) => e.data?.label).length;
    expect(labelled(null)).toBe(1);
    expect(labelled(pairs[0][0])).toBeGreaterThan(1);
    expect(drawEdges(KAFKA_RACKS, layout(KAFKA_RACKS), null).every((e) => e.data?.label)).toBe(true);
  });

  it('spreads the chips of lines through one gap, so none sits on another', () => {
    const crowded = {
      ...KAFKA_RACKS,
      edges: [
        edge({
          from: 'kafka:broker:1',
          to: 'kafka:broker:3',
          kind: 'co-replication',
          id: 'x1',
          tone: 'warn',
          words: 'out of sync',
          count: 3,
        }),
        edge({
          from: 'kafka:broker:2',
          to: 'kafka:broker:3',
          kind: 'co-replication',
          id: 'x2',
          tone: 'danger',
          words: 'offline',
          count: 2,
        }),
      ],
    };
    const [a, b] = drawEdges(crowded, layout(crowded), null);
    expect([a.data?.slot, b.data?.slot]).toEqual([0, 1]);
    expect(a.data?.slots).toBe(2);
  });

  it('says how many columns a line crosses, so its chip is not put over a box in between', () => {
    const [far] = drawEdges(RABBIT_SPLIT, layout(RABBIT_SPLIT), null).filter((e) => e.id.startsWith('partition'));
    const [near] = drawEdges(KAFKA_RACKS, layout(KAFKA_RACKS), null);
    expect(far.data?.span).toBe(2);
    expect(near.data?.span).toBe(0);
  });

  it('draws parallel lines between the same two nodes as one line and one chip, worst tone first', () => {
    const pair = {
      ...KAFKA_RACKS,
      edges: [
        edge({
          from: 'kafka:broker:1',
          to: 'kafka:broker:2',
          kind: 'co-replication',
          id: 'p1',
          words: '179 shared partitions',
          count: 179,
        }),
        edge({
          from: 'kafka:broker:2',
          to: 'kafka:broker:1',
          kind: 'partition',
          id: 'p2',
          tone: 'warn',
          words: '179 with a copy out of sync',
          count: 179,
        }),
      ],
    };
    const edges = drawEdges(pair, layout(pair), null);
    expect(edges).toHaveLength(1);
    expect(edges[0].data).toMatchObject({ tone: 'warn', label: String.fromCodePoint(0x26a0) + ' 179' });
    expect(edges[0].data?.title).toContain('179 shared partitions');
    expect(edges[0].data?.title).toContain('179 with a copy out of sync');
  });

  it('joins a node to an outside endpoint beneath it top to bottom, with its chip at the middle', () => {
    const [federation] = drawEdges(RABBIT_SPLIT, layout(RABBIT_SPLIT), null).filter((e) =>
      e.id.startsWith('federation'),
    );
    expect([federation.sourceHandle, federation.targetHandle].sort((a, b) => a!.localeCompare(b!))).toEqual(['b', 't']);
    expect(federation.data?.span).toBe(0);
  });

  it('draws a three-node cluster with outside endpoints within a frame like the one at 1440, so it opens uncropped', () => {
    // The canvas at 1440 wide beside the panel, about 800 by 590.
    expect(readableView(800, 590, layout(RABBIT_SPLIT).bounds).cropped).toBe(false);
    expect(readableView(800, 590, layout(KAFKA_COMBINED).bounds).cropped).toBe(false);
  });

  it('draws no edge to a node the read did not include', () => {
    const lost = {
      ...KAFKA_RACKS,
      edges: [edge({ from: 'kafka:broker:1', to: 'kafka:broker:99', kind: 'co-replication' })],
    };
    expect(drawEdges(lost, layout(lost), null)).toEqual([]);
  });

  it('is unaffected by a measure', () => {
    expect(measure({ key: 'memory', label: 'Memory' }).value).toBeNull();
  });
});
