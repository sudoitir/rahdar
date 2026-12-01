import { MarkerType, type Edge, type Node } from '@xyflow/react';

import type { GraphEdge, GraphGroup, GraphNode, TopologyGraph } from './api.ts';
import { edgeLabel, nodeSentence, otherGroups } from './graphFacts.ts';

/**
 * The neutral layout: deterministic columns, no solver, so a refresh never moves a box. Where a box goes
 * depends only on the node ids, the groups that place them and the node's mark, never on a measure, a word
 * or a tone, which change on every read. Frames are drawn for the group that places a node (`groupIds[0]`);
 * a node's other groups are stated on its box, since a frame around members spread over several columns
 * would enclose boxes that are not members.
 *
 *   - a pair stacks its serving boxes above the rest, a split brain's two serving boxes side by side,
 *     and a standby that is behind set off to the inline end
 *   - a cluster is a grid of boxes in rows
 *   - a rack, a quorum or any other group is a column
 *   - outside nodes are the last frame, on the far side
 */

/** Box geometry, absolute pixels the canvas cannot negotiate with: the box is exactly this tall whatever it holds. */
export const NODE_W = 260;
export const NODE_H = 176;
/** The reduced box above {@link DENSE_THRESHOLD}: name, state and role only. */
export const DENSE_NODE_H = 76;
const FRAME_PAD = 20;
const FRAME_HEAD = 56;
const FRAME_GAP = 44;
const COL_GAP = 20;
const ROW_GAP = 16;
/** How far a standby that is behind sits to the inline end of its slot; within the frame's padding. */
export const OFFSET_DX = 18;
const CLUSTER_PER_ROW = 3;
const DENSE_CLUSTER_PER_ROW = 4;
const DENSE_COLUMN_ROWS = 8;

/**
 * Above this many nodes the boxes are reduced (ADR-0056): the load figures and the reason leave the box and
 * stay in the panel and the table, and the canvas says so.
 */
export const DENSE_THRESHOLD = 24;

export interface BoxData extends Record<string, unknown> {
  node: GraphNode;
  /** The box's accessible name. */
  sentence: string;
  dense: boolean;
  /** The groups the node is in, by label, the one that places it first. */
  groups: string[];
}

export interface FrameData extends Record<string, unknown> {
  group: GraphGroup;
}

export type LayoutNode = Node<BoxData, 'box'> | Node<FrameData, 'frame'>;

/** Where a box sits: its place in the pane, and in the keyboard's columns and rows. */
export interface Slot {
  x: number;
  y: number;
  column: number;
  row: number;
}

export interface TopologyLayout {
  nodes: LayoutNode[];
  slots: ReadonlyMap<string, Slot>;
  /** The boxes in their keyboard columns, left to right, top to bottom within a column. */
  columns: string[][];
  dense: boolean;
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

const byName = (a: GraphNode, b: GraphNode) => a.name.localeCompare(b.name) || a.id.localeCompare(b.id);
const isServing = (n: GraphNode) => n.mark === 'live' || n.mark === 'split';

interface Cell {
  node: GraphNode;
  col: number;
  row: number;
  dx: number;
}

/** The cells of one frame, and how many columns and rows it holds. */
function arrange(
  group: GraphGroup,
  members: GraphNode[],
  dense: boolean,
): { cells: Cell[]; cols: number; rows: number } {
  const sorted = [...members].sort(byName);
  let cells: Cell[];
  if (group.kind === 'pair') {
    const above = sorted.filter(isServing);
    const below = sorted.filter((n) => !isServing(n));
    cells = [
      ...above.map((node, col) => ({ node, col, row: 0, dx: 0 })),
      ...below.map((node, col) => ({
        node,
        col,
        row: above.length > 0 ? 1 : 0,
        dx: node.mark === 'behind' ? OFFSET_DX : 0,
      })),
    ];
  } else if (group.kind === 'cluster') {
    const perRow = Math.min(sorted.length, dense ? DENSE_CLUSTER_PER_ROW : CLUSTER_PER_ROW);
    cells = sorted.map((node, i) => ({ node, col: i % perRow, row: Math.floor(i / perRow), dx: 0 }));
  } else {
    const perColumn = dense ? DENSE_COLUMN_ROWS : sorted.length;
    cells = sorted.map((node, i) => ({ node, col: Math.floor(i / perColumn), row: i % perColumn, dx: 0 }));
  }
  return { cells, cols: Math.max(...cells.map((c) => c.col)) + 1, rows: Math.max(...cells.map((c) => c.row)) + 1 };
}

/** Where each kind of frame goes, left to right: the brokers' groups first, the quorum after them, the outside last. */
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
    .sort((a, b) => {
      return KIND_ORDER[a.group.kind] - KIND_ORDER[b.group.kind] || a.group.id.localeCompare(b.group.id);
    });
}

export function layout(graph: TopologyGraph): TopologyLayout {
  const dense = graph.nodes.length > DENSE_THRESHOLD;
  const boxH = dense ? DENSE_NODE_H : NODE_H;
  const nodes: LayoutNode[] = [];
  const slots = new Map<string, Slot>();
  const columns: string[][] = [];
  let x = 0;
  for (const { group, members } of orderedFrames(graph)) {
    const { cells, cols, rows } = arrange(group, members, dense);
    const offset = cells.some((c) => c.dx > 0) ? OFFSET_DX : 0;
    const width = 2 * FRAME_PAD + cols * NODE_W + (cols - 1) * COL_GAP + offset;
    const height = FRAME_HEAD + rows * boxH + (rows - 1) * ROW_GAP + FRAME_PAD;
    const frameId = `frame:${group.id}`;
    nodes.push({
      id: frameId,
      type: 'frame',
      position: { x, y: 0 },
      width,
      height,
      draggable: false,
      connectable: false,
      selectable: false,
      focusable: false,
      data: { group },
    });
    const first = columns.length;
    for (let c = 0; c < cols; c += 1) columns.push([]);
    for (const { node, col, row, dx } of [...cells].sort((a, b) => a.row - b.row)) {
      const px = FRAME_PAD + col * (NODE_W + COL_GAP) + dx;
      const py = FRAME_HEAD + row * (boxH + ROW_GAP);
      slots.set(node.id, { x: x + px, y: py, column: first + col, row });
      columns[first + col].push(node.id);
      nodes.push({
        id: node.id,
        type: 'box',
        parentId: frameId,
        extent: 'parent',
        position: { x: px, y: py },
        // Sized up front, so React Flow places the box inside its frame on the first pass.
        width: NODE_W,
        height: boxH,
        draggable: false,
        connectable: false,
        data: {
          node,
          sentence: nodeSentence(graph, node),
          dense,
          groups: [...(group.id === NO_GROUP.id ? [] : [group.label]), ...otherGroups(graph, node)],
        },
      });
    }
    x += width + FRAME_GAP;
  }
  return { nodes, slots, columns, dense };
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
  if (from.column === to.column) {
    return Math.abs(from.row - to.row) === 1 ? { source: 'b', target: 't' } : { source: 'l', target: 'l' };
  }
  return from.column < to.column ? { source: 'r', target: 'l' } : { source: 'l', target: 'r' };
}

/** The edges, drawn between the slots by tone, dashed when broken, with an arrowhead when directed. */
export function drawEdges(graph: TopologyGraph, placed: TopologyLayout, chosenId: string | null): Edge[] {
  const labelAll = graph.edges.length <= LABEL_EDGE_LIMIT;
  return graph.edges.flatMap((edge) => {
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
        source: flip ? edge.to : edge.from,
        target: flip ? edge.from : edge.to,
        sourceHandle: source,
        targetHandle: target,
        label: marked ? edgeLabel(edge) : undefined,
        interactionWidth: 0,
        style: {
          stroke,
          strokeWidth: edge.tone === 'ok' ? 1.5 : 2.5,
          strokeDasharray: edge.broken ? '6 4' : undefined,
        },
        markerStart: edge.directed && flip ? { type: MarkerType.ArrowClosed, color: stroke } : undefined,
        markerEnd: edge.directed && !flip ? { type: MarkerType.ArrowClosed, color: stroke } : undefined,
        data: { tone: edge.tone },
      } satisfies Edge,
    ];
  });
}
