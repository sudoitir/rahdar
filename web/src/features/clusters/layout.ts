import { MarkerType, type Edge, type Node } from '@xyflow/react';

import type { GraphEdge, GraphGroup, GraphNode, TopologyGraph } from './api.ts';
import { edgeLabel, edgeSentence, nodeSentence, voterWords } from './graphFacts.ts';

/**
 * The neutral layout: deterministic columns, no solver, so a refresh never moves a box. Where a box goes
 * depends only on the node ids, the groups that place them and the node's name, never on a mark, a measure, a word
 * or a tone, which change on every read. Frames are drawn for the group that places a node (`groupIds[0]`).
 *
 *   - a pair stacks its members in a fixed order by their names, whatever serves or whatever a node calls itself: a
 *     failover or a lagging backup changes a box's words and mark, never its place
 *   - a cluster is a grid of boxes in rows
 *   - a rack or any other group is a column
 *   - outside nodes are a row of their own beneath the cluster's frames, in short boxes
 *   - a controller quorum is a band above the frames, never a frame: its voters are often brokers that a
 *     rack or the cluster already frames, so the band names them, the leader and the lag instead
 */

/** Box geometry, absolute pixels the canvas cannot negotiate with: the box is exactly this tall whatever it holds. */
export const NODE_W = 250;
export const NODE_H = 228;
/** The reduced box above {@link DENSE_THRESHOLD}: name, state and role only. */
export const DENSE_NODE_H = 88;
const FRAME_PAD = 16;
const FRAME_HEAD = 100;
const FRAME_GAP = 64;
// Wide enough that an edge's chip (a count, or a sign and a count) sits in the gap and covers no box.
const COL_GAP = 48;
const ROW_GAP = 36;
const CLUSTER_PER_ROW = 3;
const DENSE_CLUSTER_PER_ROW = 4;
const DENSE_COLUMN_ROWS = 8;

const BAND_GAP = 28;
/** The space between the cluster's frames and the row of outside endpoints beneath them. */
const OUTSIDE_GAP = 36;
const BAND_HEAD = 72;
const BAND_MIN_W = 560;
const VOTER_W = 248;
const VOTER_H = 44;

/**
 * Above this many nodes the boxes are reduced (ADR-0056): the load figures and the reason leave the box and
 * stay in the panel and the table, and the canvas says so. At or below it the diagram opens at a size whose
 * text can be read.
 */
export const DENSE_THRESHOLD = 12;

export interface BoxData extends Record<string, unknown> {
  node: GraphNode;
  /** The box's sentence: who it is, where, and how it is. It is the box's description. */
  sentence: string;
  dense: boolean;
}

export interface FrameData extends Record<string, unknown> {
  group: GraphGroup;
}

/** One voter of a quorum, as the band lists it. */
export interface Voter {
  id: string;
  name: string;
  leader: boolean;
  /** Its lag behind the leader, in words. */
  lag: string;
}

export interface BandData extends Record<string, unknown> {
  group: GraphGroup;
  voters: Voter[];
}

export type LayoutNode = Node<BoxData, 'box'> | Node<FrameData, 'frame'> | Node<BandData, 'quorum'>;

/** Where a box sits: its place in the pane, and in the keyboard's columns and rows. */
export interface Slot {
  x: number;
  y: number;
  column: number;
  row: number;
  /** 0 for the cluster's frames, 1 for the row of outside endpoints beneath them. */
  tier: 0 | 1;
}

export interface TopologyLayout {
  nodes: LayoutNode[];
  slots: ReadonlyMap<string, Slot>;
  /** The boxes in their keyboard columns, left to right, top to bottom within a column. */
  columns: string[][];
  dense: boolean;
  /** The size of the whole drawing, for fitting it. */
  bounds: { width: number; height: number };
}

/** The mark vocabulary, exported so the legend and the boxes cannot drift apart. */
export const NODE_MARKS: ReadonlyArray<{ kind: NonNullable<GraphNode['mark']>; label: string }> = [
  { kind: 'live', label: 'serving' },
  { kind: 'split', label: 'split brain' },
  { kind: 'standby', label: 'standby, in sync' },
  { kind: 'behind', label: 'replication behind' },
  { kind: 'down', label: 'stopped or unreachable' },
  { kind: 'unmanaged', label: 'discovered, no management URL' },
];

const NO_GROUP: GraphGroup = { id: 'none', kind: 'cluster', label: 'Nodes', tone: 'unknown', words: null };

/** A plain code-unit comparison: where a box goes must not depend on the browser's locale. */
function compare(a: string, b: string): number {
  if (a < b) return -1;
  return a > b ? 1 : 0;
}

const byName = (a: GraphNode, b: GraphNode) => compare(a.name, b.name) || compare(a.id, b.id);

/**
 * A pair's static order: by the node's own name and id, which no failover changes. Never by role, mark or what serves:
 * Artemis moves a node's own designation at a failover, so a role is not a stable key.
 */
const byIdentity = byName;

interface Cell {
  id: string;
  col: number;
  row: number;
}

interface FrameMeta {
  group: GraphGroup;
  cells: Cell[];
  width: number;
  height: number;
}

/** The cells of one frame, and how many columns and rows it holds. */
function arrange(
  group: GraphGroup,
  members: GraphNode[],
  dense: boolean,
): { cells: Cell[]; cols: number; rows: number } {
  let cells: Cell[];
  if (group.kind === 'pair') {
    cells = [...members].sort(byIdentity).map((node, row) => ({ id: node.id, col: 0, row }));
  } else {
    const sorted = [...members].sort(byName);
    if (group.kind === 'cluster' || group.kind === 'external') {
      const perRow = Math.min(sorted.length, dense ? DENSE_CLUSTER_PER_ROW : CLUSTER_PER_ROW);
      cells = sorted.map((node, i) => ({ id: node.id, col: i % perRow, row: Math.floor(i / perRow) }));
    } else {
      const perColumn = dense ? DENSE_COLUMN_ROWS : sorted.length;
      cells = sorted.map((node, i) => ({ id: node.id, col: Math.floor(i / perColumn), row: i % perColumn }));
    }
  }
  return { cells, cols: Math.max(...cells.map((c) => c.col)) + 1, rows: Math.max(...cells.map((c) => c.row)) + 1 };
}

/** Where each kind of frame goes, left to right: the brokers' groups first, the quorum's controllers after them, the outside last. */
const KIND_ORDER: Record<GraphGroup['kind'], number> = { pair: 0, cluster: 1, rack: 2, quorum: 3, external: 4 };

/** Frames in a fixed order: by kind, then by id. */
function orderedFrames(graph: TopologyGraph): Array<{ group: GraphGroup; members: GraphNode[] }> {
  const known = new Map(graph.groups.map((g) => [g.id, g]));
  const members = new Map<string, GraphNode[]>();
  for (const node of graph.nodes) {
    const id = node.groupIds[0] && known.has(node.groupIds[0]) ? node.groupIds[0] : NO_GROUP.id;
    members.set(id, [...(members.get(id) ?? []), node]);
  }
  return [...members]
    .map(([id, nodes]) => ({ group: known.get(id) ?? NO_GROUP, members: nodes }))
    .sort((a, b) => KIND_ORDER[a.group.kind] - KIND_ORDER[b.group.kind] || compare(a.group.id, b.group.id));
}

function votersOf(graph: TopologyGraph, group: GraphGroup): Voter[] {
  return graph.nodes
    .filter((n) => n.groupIds.includes(group.id))
    .sort(byName)
    .map((n) => ({
      id: n.id,
      name: n.name,
      leader: n.name === group.quorum?.leader || n.id === group.quorum?.leader,
      lag: voterWords(n),
    }));
}

/** Where everything is: a function of the node ids, groups and roles only, so it is the same on every read of one shape. */
export interface Geometry {
  bands: Array<{ id: string; groupId: string; y: number; width: number; height: number }>;
  frames: Array<{ id: string; groupId: string; x: number; y: number; width: number; height: number }>;
  boxes: Array<{ id: string; frameId: string; x: number; y: number; height: number }>;
  slots: ReadonlyMap<string, Slot>;
  columns: string[][];
  dense: boolean;
  /** The size of the whole drawing, for fitting it. */
  bounds: { width: number; height: number };
}

/** The shape of a graph: what a refresh that changes only a figure, a word or a state leaves alone. */
export function shapeOf(graph: TopologyGraph): string {
  return `${graph.signature}|${graph.nodes.map((n) => n.id).join(',')}`;
}

export function placeGeometry(graph: TopologyGraph): Geometry {
  const dense = graph.nodes.length > DENSE_THRESHOLD;
  // Outside endpoints have no figures: their boxes are always the short ones.
  const heightOf = (group: GraphGroup) => (dense || group.kind === 'external' ? DENSE_NODE_H : NODE_H);
  const metas: FrameMeta[] = orderedFrames(graph).map(({ group, members }) => {
    const { cells, cols, rows } = arrange(group, members, dense);
    return {
      group,
      cells,
      width: 2 * FRAME_PAD + cols * NODE_W + (cols - 1) * COL_GAP,
      height: FRAME_HEAD + rows * heightOf(group) + (rows - 1) * ROW_GAP + FRAME_PAD,
    };
  });
  // The cluster's own frames run left to right; the outside endpoints are a second row beneath them, so the
  // diagram is no wider for them.
  const inside = metas.filter((m) => m.group.kind !== 'external');
  const outside = metas.filter((m) => m.group.kind === 'external');
  const rowWidth = (row: FrameMeta[]) => row.reduce((w, m) => w + m.width, 0) + Math.max(0, row.length - 1) * FRAME_GAP;
  const framesW = Math.max(rowWidth(inside), rowWidth(outside));

  // The quorum bands go first, above the frames, as wide as the drawing.
  const bandW = Math.max(framesW, BAND_MIN_W);
  const perRow = Math.max(1, Math.floor((bandW - 2 * FRAME_PAD) / VOTER_W));
  const bands: Geometry['bands'] = [];
  let top = 0;
  for (const group of graph.groups.filter((g) => g.kind === 'quorum')) {
    const voters = graph.nodes.filter((n) => n.groupIds.includes(group.id)).length;
    const height = BAND_HEAD + Math.ceil(voters / perRow) * VOTER_H + FRAME_PAD;
    bands.push({ id: `band:${group.id}`, groupId: group.id, y: top, width: bandW, height });
    top += height + BAND_GAP;
  }

  const frames: Geometry['frames'] = [];
  const boxes: Geometry['boxes'] = [];
  const slots = new Map<string, Slot>();
  const columns: string[][] = [];
  /** Lays a row of frames from `y`; resolves to the row's height. */
  const placeRow = (row: FrameMeta[], y: number, tier: 0 | 1): number => {
    let x = 0;
    let rowH = 0;
    for (const { group, cells, width, height } of row) {
      const frameId = `frame:${group.id}`;
      const boxH = heightOf(group);
      frames.push({ id: frameId, groupId: group.id, x, y, width, height });
      rowH = Math.max(rowH, height);
      const cols = Math.max(...cells.map((c) => c.col)) + 1;
      const first = columns.length;
      for (let c = 0; c < cols; c += 1) columns.push([]);
      for (const { id, col, row: r } of [...cells].sort((p, q) => p.row - q.row)) {
        const px = FRAME_PAD + col * (NODE_W + COL_GAP);
        const py = FRAME_HEAD + r * (boxH + ROW_GAP);
        slots.set(id, { x: x + px, y: y + py, column: first + col, row: r, tier });
        columns[first + col].push(id);
        boxes.push({ id, frameId, x: px, y: py, height: boxH });
      }
      x += width + FRAME_GAP;
    }
    return rowH;
  };
  const insideH = placeRow(inside, top, 0);
  const outsideY = top + insideH + (inside.length > 0 ? OUTSIDE_GAP : 0);
  const outsideH = placeRow(outside, outsideY, 1);
  return {
    bands,
    frames,
    boxes,
    slots,
    columns,
    dense,
    bounds: {
      width: Math.max(framesW, bands.length ? bandW : 0),
      height: outside.length > 0 ? outsideY + outsideH : top + insideH,
    },
  };
}

/** The nodes React Flow draws: the geometry with this read's words and figures put into it. */
export function layout(graph: TopologyGraph, geometry: Geometry = placeGeometry(graph)): TopologyLayout {
  const groups = new Map(graph.groups.map((g) => [g.id, g]));
  const byId = new Map(graph.nodes.map((n) => [n.id, n]));
  const nodes: LayoutNode[] = [];
  for (const band of geometry.bands) {
    const group = groups.get(band.groupId)!;
    nodes.push({
      id: band.id,
      type: 'quorum',
      position: { x: 0, y: band.y },
      width: band.width,
      height: band.height,
      draggable: false,
      connectable: false,
      selectable: false,
      focusable: false,
      data: { group, voters: votersOf(graph, group) },
    });
  }
  for (const frame of geometry.frames) {
    nodes.push({
      id: frame.id,
      type: 'frame',
      position: { x: frame.x, y: frame.y },
      width: frame.width,
      height: frame.height,
      draggable: false,
      connectable: false,
      selectable: false,
      focusable: false,
      data: { group: groups.get(frame.groupId) ?? NO_GROUP },
    });
    for (const box of geometry.boxes.filter((b) => b.frameId === frame.id)) {
      const node = byId.get(box.id)!;
      nodes.push({
        id: box.id,
        type: 'box',
        parentId: frame.id,
        extent: 'parent',
        position: { x: box.x, y: box.y },
        // Sized up front, so React Flow places the box inside its frame on the first pass.
        width: NODE_W,
        height: box.height,
        draggable: false,
        connectable: false,
        data: { node, sentence: nodeSentence(graph, node), dense: geometry.dense || box.height === DENSE_NODE_H },
      });
    }
  }
  return { nodes, slots: geometry.slots, columns: geometry.columns, dense: geometry.dense, bounds: geometry.bounds };
}

const STROKE: Record<GraphEdge['tone'], string> = {
  ok: 'var(--as-graph-edge)',
  unknown: 'var(--as-graph-edge)',
  warn: 'var(--as-graph-edge-behind)',
  danger: 'var(--as-danger)',
};

/** Above this many edges only the ones in trouble, and the chosen node's, carry a label. */
export const LABEL_EDGE_LIMIT = 12;

/** Which sides of two boxes an edge joins: along a column down the middle, across columns side to side. */
function sides(from: Slot, to: Slot): { source: string; target: string } {
  // A row beneath another is joined top to bottom.
  if (from.tier !== to.tier) return from.y < to.y ? { source: 'b', target: 't' } : { source: 't', target: 'b' };
  if (from.column === to.column) {
    return Math.abs(from.row - to.row) === 1 ? { source: 'b', target: 't' } : { source: 'l', target: 'l' };
  }
  return from.column < to.column ? { source: 'r', target: 'l' } : { source: 'l', target: 'r' };
}

const TONE_RANK: Record<GraphEdge['tone'], number> = { ok: 0, unknown: 1, warn: 2, danger: 3 };

/** One edge in place of several that join the same two nodes: the worst tone, its count, every set of words. */
interface Joined {
  edge: GraphEdge;
  title: string;
}

/**
 * Edges that join the same two nodes (two kinds of line, or one each way) are drawn as one line with one chip, so two
 * chips never sit in one place. The worst tone and its count stand for the line, and the title lists every set of words.
 */
function joinParallel(graph: TopologyGraph): Joined[] {
  const groups = new Map<string, GraphEdge[]>();
  for (const edge of graph.edges) {
    const key = [edge.from, edge.to].sort(compare).join('|');
    groups.set(key, [...(groups.get(key) ?? []), edge]);
  }
  return [...groups.values()].map((edges) => {
    const worst = edges.reduce((w, e) => (TONE_RANK[e.tone] > TONE_RANK[w.tone] ? e : w), edges[0]);
    return {
      edge:
        edges.length === 1
          ? worst
          : {
              ...worst,
              words: edges.map((e) => e.words).join('; '),
              broken: edges.some((e) => e.broken),
              directed: edges.every((e) => e.directed),
            },
      title: edges.map((e) => edgeSentence(graph, e)).join('; '),
    };
  });
}

/** The edges, drawn between the slots by tone, dashed when broken, with an arrowhead when directed. */
export function drawEdges(graph: TopologyGraph, placed: TopologyLayout, chosenId: string | null): Edge[] {
  const joined = joinParallel(graph);
  const labelAll = joined.length <= LABEL_EDGE_LIMIT;
  const drawn = joined.flatMap(({ edge, title }) => {
    const from = placed.slots.get(edge.from);
    const to = placed.slots.get(edge.to);
    if (!from || !to) return [];
    const [a, b] = from.column <= to.column ? [from, to] : [to, from];
    const flip = a !== from;
    const { source, target } = sides(a, b);
    const stroke = STROKE[edge.tone];
    const marked =
      labelAll ||
      edge.tone === 'warn' ||
      edge.tone === 'danger' ||
      edge.broken ||
      edge.from === chosenId ||
      edge.to === chosenId;
    return [
      {
        id: edge.id,
        type: 'link',
        source: flip ? edge.to : edge.from,
        target: flip ? edge.from : edge.to,
        sourceHandle: source,
        targetHandle: target,
        interactionWidth: 0,
        style: {
          stroke,
          strokeWidth: edge.tone === 'ok' ? 1.5 : 2.5,
          strokeDasharray: edge.broken ? '6 4' : undefined,
        },
        markerStart: edge.directed && flip ? { type: MarkerType.ArrowClosed, color: stroke } : undefined,
        markerEnd: edge.directed && !flip ? { type: MarkerType.ArrowClosed, color: stroke } : undefined,
        data: {
          tone: edge.tone,
          label: marked ? edgeLabel(edge) : null,
          title,
          slot: 0,
          slots: 1,
          // Columns crossed: a line to a row beneath crosses none.
          span: from.tier === to.tier ? Math.abs(from.column - to.column) : 0,
        },
      } satisfies Edge,
    ];
  });
  // Chips on lines between the same two columns are spread along the gap, so they do not sit on one another.
  const keyOf = (e: Edge) =>
    `${e.sourceHandle}${e.targetHandle}:${placed.slots.get(e.source)?.column}>${placed.slots.get(e.target)?.column}`;
  const labelled = new Map<string, number>();
  for (const e of drawn) if (e.data?.label) labelled.set(keyOf(e), (labelled.get(keyOf(e)) ?? 0) + 1);
  const next = new Map<string, number>();
  return drawn.map((e) => {
    if (!e.data?.label) return e;
    const key = keyOf(e);
    const slot = next.get(key) ?? 0;
    next.set(key, slot + 1);
    return { ...e, data: { ...e.data, slot, slots: labelled.get(key) ?? 1 } };
  });
}
