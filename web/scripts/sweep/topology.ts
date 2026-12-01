/**
 * The Topology screen of the seeded clusters, for the screenshot sweep (Observe -> Topology, one screen for every system).
 *
 * They run against the clusters `scripts/qa-seed.sh` registers: the Artemis cluster (`:cluster`), the Kafka cluster
 * "events" (`:kafka`) and the RabbitMQ cluster "rabbit" (`:rabbit`). Every scene is real: the page is read from the live
 * stack, nothing is stubbed. Each route is captured as a plain page (the graph with its health strip, notes and the
 * attention list below it), then loading, error and empty from its `data` call, and the scenes below.
 *
 *   node-panel      the first box of the diagram chosen with the pointer: the panel beside it, named for that node
 *   table           the table twin of the diagram (the same facts, one row per node)
 *   keyboard-panel  Tab to the diagram, an arrow to the next box, Enter: focus is in the panel, with its ring
 *   deep-link-node  the chosen node's address (?node=) opened afresh: the panel is restored from the address alone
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
import type { Locator, Page } from '@playwright/test';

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

const diagram = (page: Page) => page.getByRole('group', { name: 'Cluster topology' });
/** A node's box: the diagram's buttons that carry a pressed state (the view controls beside them do not). */
const firstBox = (page: Page) => diagram(page).locator('button[aria-pressed]').first();
const panel = (page: Page) => page.getByRole('complementary', { name: 'Chosen node' });

/** The diagram has been drawn: a spinner is not a capture of the screen. */
async function drawn(page: Page) {
  await firstBox(page).waitFor({ timeout: 30_000 });
}

/** A box's name: the first line of its text. */
async function nameOf(box: Locator) {
  return ((await box.innerText()).split('\n')[0] ?? '').trim();
}

/** Waits for the panel to be about the named node, not the placeholder that precedes a choice. */
async function panelOf(page: Page, name: string) {
  await panel(page).getByRole('heading', { level: 2, name, exact: true }).waitFor();
  await settle(page);
}

/** Chooses the first box with the pointer; resolves to its name. */
async function chooseFirstNode(page: Page) {
  await drawn(page);
  const box = firstBox(page);
  const name = await nameOf(box);
  await box.click();
  await panelOf(page, name);
  return name;
}

/** Shows the table twin. */
async function showTable(page: Page) {
  await drawn(page);
  await page.locator('label', { hasText: 'Table' }).first().click();
  // The grid's first row, not the grid: the grid is there before its rows are drawn.
  await page.getByRole('grid', { name: 'Nodes' }).getByRole('gridcell').first().waitFor({ timeout: 30_000 });
  await settle(page);
}

/** Tabs from the top of the page to the diagram's one tab stop, moves to the next box, and opens its panel with Enter. */
async function keyboardPanel(page: Page) {
  await drawn(page);
  for (let presses = 0; presses < 80; presses += 1) {
    if ((await diagram(page).locator('button[aria-pressed]:focus').count()) > 0) break;
    await page.keyboard.press('Tab');
  }
  await diagram(page).locator('button[aria-pressed]:focus').waitFor({ timeout: 2_000 });
  await page.keyboard.press('ArrowRight');
  const name = await nameOf(diagram(page).locator('button[aria-pressed]:focus'));
  await page.keyboard.press('Enter');
  await panelOf(page, name);
  // Focus is in the panel, which shows its ring.
  await panel(page).locator('section:focus').waitFor({ timeout: 2_000 });
}

/** Chooses the first box, then opens the address it wrote afresh: the panel comes back from the address alone. */
async function deepLinkNode(page: Page) {
  const name = await chooseFirstNode(page);
  await page.goto(page.url());
  await drawn(page);
  await panelOf(page, name);
}

const SCENES: Scene[] = [
  { id: 'node-panel', act: async (page) => void (await chooseFirstNode(page)) },
  { id: 'table', act: showTable },
  { id: 'keyboard-panel', act: keyboardPanel },
  { id: 'deep-link-node', act: deepLinkNode },
];

const topology = (id: string, cluster: string): RouteSpec => ({
  area: 'topology',
  id,
  path: `/clusters/:${cluster}/topology`,
  data: [graphCall(cluster)],
  forbidden: true,
  ready: drawn,
  scenes: SCENES,
});

export const TOPOLOGY_ROUTES: RouteSpec[] = [
  topology('topology-artemis', 'cluster'),
  topology('topology-kafka', 'kafka'),
  topology('topology-rabbitmq', 'rabbit'),
];
