import type { ClusterSummary } from '../clusters/index.ts';
import type { Board, BoardRequest, Panel } from './api.ts';

let made = 0;
/** Unique on its board. */
export const newId = () => `p${Date.now().toString(36)}${(made++).toString(36)}`;

export const panelOf = (panel: Partial<Panel> & Pick<Panel, 'kind'>): Panel => ({
  id: newId(),
  title: null,
  width: 2,
  metric: panel.kind === 'ALERTS' ? null : 'openbroker.backlog',
  clusters: [],
  name: null,
  splitBy: panel.kind === 'TOP' ? 'SUBSCRIPTION' : 'TOTAL',
  top: null,
  compare: false,
  warnAt: null,
  criticalAt: null,
  ...panel,
});

export type ReadyBoard = Pick<Board, 'id' | 'name' | 'range' | 'panels'>;

const figures = (clusters: string[]) =>
  (
    [
      ['waiting', 'openbroker.backlog'],
      ['in', 'openbroker.enqueued'],
      ['out', 'openbroker.acknowledged'],
      ['consumers', 'openbroker.consumer.count'],
    ] as const
  ).map(([id, metric]) => panelOf({ id, kind: 'FIGURE', metric, clusters, width: 1, compare: true }));

/**
 * The boards that are there without anyone making them: one of everything, and one for each broker system there is.
 * They follow the clusters, so they are not stored; a copy of one is.
 */
export function readyBoards(clusters: readonly ClusterSummary[]): ReadyBoard[] {
  const systems = new Map(clusters.map((c) => [c.system.id, c.system.name]));
  const board = (id: string, name: string, own: string[]): ReadyBoard => ({
    id,
    name,
    range: '6h',
    panels: [
      ...figures(own),
      panelOf({ id: 'waiting-by', kind: 'CHART', splitBy: 'CLUSTER', clusters: own }),
      panelOf({ id: 'in-by', kind: 'CHART', metric: 'openbroker.enqueued', splitBy: 'CLUSTER', clusters: own }),
      panelOf({ id: 'largest', kind: 'TOP', clusters: own, top: 8 }),
      panelOf({ id: 'alerts', kind: 'ALERTS', clusters: own }),
    ],
  });
  return [
    board('all', 'Every cluster', []),
    ...(systems.size > 1
      ? [...systems].map(([id, name]) =>
          board(
            id,
            name,
            clusters.filter((c) => c.system.id === id).map((c) => c.id),
          ),
        )
      : []),
  ];
}

/** `name`, or with the first number that makes it none of `taken`. */
export function freeName(name: string, taken: readonly string[]): string {
  const used = new Set(taken.map((t) => t.toLowerCase()));
  // 80 characters is the most the server takes.
  const cut = name.slice(0, 74);
  if (!used.has(cut.toLowerCase())) return cut;
  for (let n = 2; ; n++) if (!used.has(`${cut} ${n}`.toLowerCase())) return `${cut} ${n}`;
}

export const copyOf = (board: ReadyBoard, name: string): BoardRequest => ({
  name,
  range: board.range,
  panels: board.panels,
  audience: 'PRIVATE',
});
