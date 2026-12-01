/**
 * The Topology screen of the seeded clusters, for the screenshot sweep (Observe -> Topology, one screen for every system).
 *
 * They run against the clusters `scripts/qa-seed.sh` registers: the Artemis cluster (`:cluster`), the Kafka cluster
 * "events" (`:kafka`) and the RabbitMQ cluster "rabbit" (`:rabbit`). Every scene is real: the page is read from the live
 * stack, nothing is stubbed. Each route is captured as a plain page (the graph with its health strip, notes and the
 * attention list below it), then loading, error and empty from its `data` call, and the scenes below.
 *
 *   node-panel  the first box of the diagram chosen, as an operator does with the pointer: the panel beside it
 *   table       the table twin of the diagram (the same facts, one row per node)
 *
 * The failure states need a broker that is really down, and the sweep never stops one. A QA person reaches them on a
 * stack `just qa-up <name> <port> demo` started (the demo layer adds the second and third Kafka broker and RabbitMQ node),
 * stops the broker, waits about 15 seconds for the next read, and captures the same routes:
 *
 *   Kafka, one broker unreachable ("2 of 3 answered", the box says not reached, a partial-read notice):
 *     docker compose -p rahdar-qa-<name> stop kafka-2
 *     RAHDAR=http://127.0.0.1:<port> npm --prefix web run sweep -- --label <name> --only topology-kafka        (the plain capture and `node-panel`; `table` shows the same rows)
 *     docker compose -p rahdar-qa-<name> start kafka-2
 *
 *   RabbitMQ, one node unreachable (the strip counts it, the box says so; a network split or a memory alarm needs
 *   rabbitmqctl on the node: `docker compose -p rahdar-qa-<name> exec rabbitmq-1 rabbitmqctl set_vm_memory_high_watermark 0.0001`
 *   for the alarm, reset with `... 0.4`):
 *     docker compose -p rahdar-qa-<name> stop rabbitmq-2
 *     RAHDAR=http://127.0.0.1:<port> npm --prefix web run sweep -- --label <name> --only topology-rabbitmq
 *     docker compose -p rahdar-qa-<name> start rabbitmq-2
 *
 *   Artemis, the primary down (the backup serving, the pair in words) and its recovery with the backup behind:
 *     docker compose -p rahdar-qa-<name> stop artemis-primary
 *     RAHDAR=http://127.0.0.1:<port> npm --prefix web run sweep -- --label <name> --only topology-artemis
 *     docker compose -p rahdar-qa-<name> start artemis-primary
 *
 * See the `ui-visual-qa-loop` skill for the loop around these captures.
 */
import type { Page } from '@playwright/test';

import { settle } from './kafka.ts';
import type { DataCall, RouteSpec, Scene } from './routes.ts';

/** The graph a cluster answers when no node has answered: every field present, nothing to draw. */
const EMPTY_GRAPH = {
  system: 'unknown',
  observedAt: '2026-12-01T00:00:00Z',
  signature: 'empty',
  complete: false,
  incompleteReason: null,
  notes: [],
  withheld: [],
  strip: { tone: 'unknown', answered: 0, total: 0, items: [] },
  columns: [],
  groups: [],
  nodes: [],
  edges: [],
  omittedEdges: 0,
  attention: [],
};

const graphCall = (cluster: string): DataCall => ({
  path: `/clusters/:${cluster}/topology/graph`,
  empty: EMPTY_GRAPH,
});

/** Chooses the first box of the diagram, then waits for its panel. */
async function chooseFirstNode(page: Page) {
  await page.locator('button[aria-pressed]').first().click();
  await page.getByRole('complementary', { name: 'Chosen node' }).getByRole('heading', { level: 2 }).waitFor();
  await settle(page);
}

/** Shows the table twin. */
async function showTable(page: Page) {
  await page.locator('label', { hasText: 'Table' }).first().click();
  await page.getByRole('grid', { name: 'Nodes' }).waitFor();
  await settle(page);
}

const SCENES: Scene[] = [
  { id: 'node-panel', act: chooseFirstNode },
  { id: 'table', act: showTable },
];

const topology = (id: string, cluster: string): RouteSpec => ({
  area: 'topology',
  id,
  path: `/clusters/:${cluster}/topology`,
  data: [graphCall(cluster)],
  forbidden: true,
  scenes: SCENES,
});

export const TOPOLOGY_ROUTES: RouteSpec[] = [
  topology('topology-artemis', 'cluster'),
  topology('topology-kafka', 'kafka'),
  topology('topology-rabbitmq', 'rabbit'),
];
