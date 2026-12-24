import { MarkerType, type Edge, type Node } from '@xyflow/react';
import type { ElkNode } from 'elkjs/lib/elk-api';

import type { DependencyThing, DependencyView } from './api.ts';
import { keyOf } from './names.ts';

/** The diagram's geometry: messages flow left to right, and what is on one cluster stands in that cluster's frame. */

export const SIZE = { width: 184, height: 56 };
const FRAME = { top: 36, side: 12 };

export interface ThingData extends Record<string, unknown> {
  thing: DependencyThing;
  /** What its own broker calls it. */
  what: string;
  selected: boolean;
  dimmed: boolean;
}

export interface Placed {
  x: number;
  y: number;
  width: number;
  height: number;
}

export type Places = Record<string, Placed>;

const idOf = (t: DependencyThing) => `t${t.id}`;
const frameOf = (clusterId: string) => `c:${clusterId}`;

/** What is elsewhere is not on the cluster whose link leads there. */
const homeOf = (t: DependencyThing) => (t.type === 'ELSEWHERE' ? null : (t.clusterId ?? null));

/** What positions depend on: a refresh that finds the same things moves nothing. */
export function signatureOf(view: DependencyView): string {
  const things = view.things.map((t) => `${t.id}=${keyOf(t)}`).join('|');
  const links = view.links.map((l) => `${l.from}>${l.to}`).join('|');
  return `${things}#${links}`;
}

export function toElk(view: DependencyView): ElkNode {
  const box = (t: DependencyThing): ElkNode => ({ id: idOf(t), ...SIZE });
  const homes = [...new Set(view.things.map(homeOf))].filter((id): id is string => id !== null);
  return {
    id: 'dependencies',
    layoutOptions: {
      'elk.algorithm': 'layered',
      'elk.direction': 'RIGHT',
      // One layout through the frames, so that a link from one cluster to the next still goes to the right.
      'elk.hierarchyHandling': 'INCLUDE_CHILDREN',
      'elk.layered.considerModelOrder.strategy': 'NODES_AND_EDGES',
      'elk.layered.spacing.nodeNodeBetweenLayers': '44',
      'elk.spacing.nodeNode': '18',
    },
    children: [
      ...homes.map((id) => ({
        id: frameOf(id),
        layoutOptions: {
          'elk.padding': `[top=${FRAME.top},left=${FRAME.side},bottom=${FRAME.side},right=${FRAME.side}]`,
          'elk.layered.spacing.nodeNodeBetweenLayers': '44',
          'elk.spacing.nodeNode': '18',
        },
        children: view.things.filter((t) => homeOf(t) === id).map(box),
      })),
      ...view.things.filter((t) => homeOf(t) === null).map(box),
    ],
    edges: view.links.map((l, i) => ({ id: `l${i}`, sources: [`t${l.from}`], targets: [`t${l.to}`] })),
  };
}

export function placesOf(laidOut: ElkNode): Places {
  const out: Places = {};
  const take = (node: ElkNode) => {
    out[node.id] = { x: node.x ?? 0, y: node.y ?? 0, width: node.width ?? 0, height: node.height ?? 0 };
    node.children?.forEach(take);
  };
  laidOut.children?.forEach(take);
  return out;
}

/** The things on a way through this one, itself included. */
export function throughOf(view: DependencyView, id: number): Set<number> {
  const seen = new Set([id]);
  for (const [from, to] of [
    ['from', 'to'],
    ['to', 'from'],
  ] as const) {
    const next = new Map<number, number[]>();
    for (const l of view.links) next.set(l[from], [...(next.get(l[from]) ?? []), l[to]]);
    const walked = new Set([id]);
    const stack = [id];
    while (stack.length) {
      for (const n of next.get(stack.pop()!) ?? []) {
        if (walked.has(n)) continue;
        walked.add(n);
        seen.add(n);
        stack.push(n);
      }
    }
  }
  return seen;
}

const FIXED = { draggable: false, connectable: false, focusable: false, selectable: false } as const;

export function toReactFlow(
  view: DependencyView,
  places: Places,
  openKey: string | undefined,
  whatOf: (t: DependencyThing) => string,
): { nodes: Node[]; edges: Edge[] } {
  const open = view.things.find((t) => keyOf(t) === openKey);
  const lit = open ? throughOf(view, open.id) : null;
  const frames: Node[] = view.clusters
    .filter((c) => places[frameOf(c.id)])
    .map((c) => {
      const { x, y, width, height } = places[frameOf(c.id)];
      return {
        id: frameOf(c.id),
        type: 'cluster',
        position: { x, y },
        width,
        height,
        ...FIXED,
        data: { name: c.name },
      };
    });
  const framed = new Set(frames.map((f) => f.id));
  const things: Node[] = view.things
    .filter((t) => places[idOf(t)])
    .map((t) => {
      const { x, y } = places[idOf(t)];
      const home = homeOf(t);
      const parentId = home && framed.has(frameOf(home)) ? frameOf(home) : undefined;
      return {
        id: idOf(t),
        type: 'thing',
        position: { x, y },
        ...SIZE,
        ...FIXED,
        parentId,
        data: {
          thing: t,
          what: whatOf(t),
          selected: t === open,
          dimmed: lit !== null && !lit.has(t.id),
        } satisfies ThingData,
      };
    });
  const known = new Set(things.map((n) => n.id));
  const edges: Edge[] = view.links
    .map((l, i) => ({
      id: `l${i}`,
      source: `t${l.from}`,
      target: `t${l.to}`,
      focusable: false,
      selectable: false,
      zIndex: 1,
      className: lit && !(lit.has(l.from) && lit.has(l.to)) ? 'dimmed' : undefined,
      markerEnd: { type: MarkerType.ArrowClosed, width: 14, height: 14, color: 'var(--as-flow-edge)' },
    }))
    .filter((e) => known.has(e.source) && known.has(e.target));
  return { nodes: [...frames, ...things], edges };
}
