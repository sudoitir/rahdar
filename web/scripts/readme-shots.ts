/**
 * The README and site screenshots: the viewport of a live page in light and dark, from the isolated QA stack, at
 * 1440x900 and scale 2. Every picture has the same 16:10 shape, so a set reads as one series; a shot that needs a
 * part lower on the page scrolls to it instead of growing the picture.
 *
 *   QA_PICTURES=1 just qa-up pictures 18080 demo=1     (demo data only, and its traffic, which the shots need running)
 *   RAHDAR=http://127.0.0.1:18080 node --experimental-strip-types web/scripts/readme-shots.ts [--set readme] [--only id,id] [--out DIR]
 *
 * Each shot is a route of the sweep (`sweep/routes.ts`) with, where it has one, the scene that acts on the page, so
 * the picture is the state the sweep reviews. Writes `<out>/<set>/<id>-<scheme>.webp` at quality 82, as the README and
 * the site use it, by default under `web/.shots`; `--out docs/img --set readme` retakes the pictures in
 * `docs/img/readme`.
 */
import { chromium, type Browser, type Page } from '@playwright/test';
import { mkdir, readFile } from 'node:fs/promises';
import { dirname, resolve } from 'node:path';
import { parseArgs } from 'node:util';
import { fileURLToPath } from 'node:url';

import { CLUSTERS } from './estate.ts';
import { BASE } from './session.ts';
import { BUSY, storeScheme } from './sweep/probes.ts';
import { ROUTES } from './sweep/routes.ts';

const WEB = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const DEFAULT_OUT = resolve(WEB, '.shots');

interface Shot {
  id: string;
  /** The sweep route this is, by its id. */
  route: string;
  /** The route's scene to act with, when the picture is a state reached by acting on the page. */
  scene?: string;
  /** Replaces the route's path. */
  path?: string;
  /** Acts on the page after it has settled, before the scene. */
  before?: (page: Page) => Promise<void>;
  /** Scrolls this heading to the top of the viewport, for a part lower on the page. */
  section?: string;
}

/**
 * A query in Message search over every cluster, run, so the picture shows the cluster column, each cluster's answer
 * in the strip and the histogram rather than an empty editor.
 */
const searchQuery = (page: Page) =>
  runQuery(page, process.env.SEARCH_QUERY ?? "SELECT * FROM regex('(?i)^orders([.]held)?$')\nLIMIT 200");

/** What each node answered to one pattern whose condition the brokers check themselves. */
async function patternQuery(page: Page) {
  await runQuery(page, `SELECT * FROM "ORDERS.#"\nWHERE props.tenant = 'acme'\nLIMIT 50`);
  await page.getByRole('tab', { name: /^Outcome/ }).click();
  await settle(page);
}

async function runQuery(page: Page, query: string) {
  await page.getByRole('textbox', { name: 'Query' }).click();
  await page.keyboard.press('ControlOrMeta+A');
  await page.keyboard.type(query);
  await page.keyboard.press('ControlOrMeta+Enter');
  await page
    .getByText('Running query')
    .waitFor({ state: 'detached', timeout: 30_000 })
    .catch(() => undefined);
  // The status line says Running until every cluster has answered.
  await page
    .getByText('Running', { exact: true })
    .first()
    .waitFor({ state: 'detached', timeout: 60_000 })
    .catch(() => undefined);
  await page.waitForTimeout(1500);
}

/** The skeleton is not busy to `settle`: wait for the list of what waits, which only a read overview has. */
async function overviewDrawn(page: Page) {
  await page.getByRole('region', { name: /^(Largest backlogs|Also waiting)$/ }).waitFor({ timeout: 30_000 });
  // The chart comes last.
  await page.getByText(/^Out /).first().waitFor({ timeout: 60_000 });
}

/** The graph and the first rates of its clients, which take two samples. */
async function flowDrawn(page: Page) {
  // Few enough paths to read their names, and a new choice fits the graph again.
  await page.getByRole('combobox', { name: 'Show' }).click();
  await page.getByRole('option').first().click();
  await page.locator('.react-flow__node').first().waitFor({ timeout: 60_000 });
  // The clients come with the first sample after the page is opened, and every route says "measuring…" until its rate is
  // known. New nodes move the graph: it is fitted once they are there.
  await page.locator('.react-flow').getByText('Producers').first().waitFor({ timeout: 90_000 });
  // Asked from outside: `waitForFunction` evaluates in the page, which the page's own policy refuses.
  const measuring = page.locator('.react-flow').getByText('measuring…', { exact: true });
  for (let i = 0; i < 120 && (await measuring.count()) > 0; i++) await page.waitForTimeout(1000);
  await page.waitForTimeout(1500);
}

/** The backlog of a group that has fallen behind, opened from its row. */
async function partitionsOpen(page: Page) {
  await page
    .getByRole('row', { name: /analytics/ })
    .getByRole('button', { name: /estimate, why/ })
    .click();
  await page.getByRole('button', { name: 'Show partitions' }).click();
  await page.getByRole('dialog').getByRole('row').nth(1).waitFor({ timeout: 30_000 });
  await settle(page);
}

/**
 * One set for every picture of the product: the README, the site's home and its guide pages read the same files
 * from docs/img/readme, so a screen looks the same wherever it is shown. The README picks the shots that show the
 * most: the estate first, then safe changes, then what no other console does across three systems.
 */
const SETS: Record<string, Shot[]> = {
  readme: [
    // 15 minutes, so the charts are full by the time the shots run, after the sweep: a young stack has no hour yet.
    { id: 'dashboard', route: 'home', path: '/?range=15m' },
    { id: 'dashboard-trends', route: 'home', path: '/?range=15m', section: 'Messages a second' },
    { id: 'dashboard-clusters', route: 'home', path: '/?range=15m', section: 'Clusters' },
    // A cluster's own first page: the same layout on every system.
    {
      id: 'overview',
      route: 'overview-artemis',
      before: overviewDrawn,
    },
    {
      id: 'overview-kafka',
      route: 'overview-kafka',
      before: overviewDrawn,
    },
    { id: 'artemis-topology', route: 'topology-artemis', scene: 'node-panel' },
    { id: 'rabbitmq-topology', route: 'topology-rabbitmq', scene: 'node-panel' },
    { id: 'kafka-group', route: 'group-lagging' },
    { id: 'offset-reset', route: 'group-lagging', scene: 'reset-preview-latest' },
    // Where a group's backlog lies, partition by partition, beside the list it is in.
    { id: 'subscriptions', route: 'subscriptions', path: '/clusters/:kafka/subscriptions', before: partitionsOpen },
    { id: 'transactions', route: 'transactions', scene: 'abort-dialog' },
    { id: 'dead-letters', route: 'dead-letters', scene: 'redrive-preview-stub' },
    // Browsed from an offset, so the table has records: following live shows rows only while traffic runs.
    { id: 'messages', route: 'messages-orders', scene: 'from-offset' },
    // Rates of clients appear after two samples; the figures and controls above the graph scroll away.
    { id: 'flow', route: 'flow', before: flowDrawn, section: 'Paths' },
    { id: 'message-search', route: 'home', path: '/search', before: searchQuery },
    // One pattern over the queues of a cluster, for the post on how one query reaches several brokers.
    { id: 'console-query', route: 'home', path: '/search', before: patternQuery },
    { id: 'config-first-run', route: 'configuration-addresses' },
    { id: 'config-recommended', route: 'configuration-recommended', section: 'Rahdar can apply these' },
  ],
};

const { values } = parseArgs({
  options: { set: { type: 'string', default: 'readme' }, only: { type: 'string' }, out: { type: 'string' } },
});
const shots = (SETS[values.set ?? 'readme'] ?? []).filter((s) => !values.only || values.only.split(',').includes(s.id));

async function settle(page: Page) {
  await page.waitForLoadState('load');
  for (let i = 0; i < 100 && (await page.evaluate(BUSY)); i++) await page.waitForTimeout(100);
  // The header says Live once the event stream is connected; a picture of "Polling" is of a page still starting.
  await page
    .getByText('Live', { exact: true })
    .first()
    .waitFor({ timeout: 15_000 })
    .catch(() => undefined);
  await page.evaluate('document.fonts.ready.then(() => true)');
  await page.waitForTimeout(800);
}

async function main() {
  const browser: Browser = await chromium.launch();
  const admin = { ...JSON.parse(await readFile(resolve(WEB, '.sweep/auth/admin.json'), 'utf8')), origins: [] };
  const probe = await browser.newContext({ storageState: admin });
  const clusters = (
    (await (await probe.request.get(`${BASE}/api/v1/clusters?size=100`)).json()) as {
      data: { id: string; name: string }[];
    }
  ).data;
  await probe.close();
  const idOf = (name: string) => clusters.find((c) => c.name === name)?.id ?? '';
  const ids = (path: string) =>
    path
      .replaceAll(':cluster', idOf(CLUSTERS.artemis))
      .replaceAll(':kafka', idOf(CLUSTERS.kafka))
      .replaceAll(':rabbit', idOf(CLUSTERS.rabbitmq));

  for (const shot of shots) {
    // Route ids repeat across systems (each has its subscriptions page), so the one with the scene is chosen.
    const candidates = ROUTES.filter((r) => r.id === shot.route);
    const route = candidates.find((r) => !shot.scene || r.scenes?.some((s) => s.id === shot.scene)) ?? candidates[0];
    const scene = route?.scenes?.find((s) => s.id === shot.scene);
    if (!route || (shot.scene && !scene)) {
      console.log(
        `FAILED  ${shot.id}: no sweep route ${shot.route}${shot.scene ? ` with the scene ${shot.scene}` : ''}`,
      );
      continue;
    }
    for (const scheme of ['light', 'dark'] as const) {
      const context = await browser.newContext({
        viewport: { width: 1440, height: 900 },
        deviceScaleFactor: 2,
        colorScheme: scheme,
        storageState: admin,
      });
      await context.addInitScript({ content: storeScheme(scheme) });
      const page = await context.newPage();
      const errors: string[] = [];
      page.on('console', (m) => m.type() === 'error' && errors.push(m.text()));
      try {
        await page.goto(`${BASE}${ids(shot.path ?? route.path)}`);
        await settle(page);
        await shot.before?.(page);
        if (scene) {
          await scene.act(page);
          await settle(page);
        }
        if (shot.section) {
          // The shell scrolls its main region, not the window: the heading's nearest scrolling ancestor is moved
          // so the heading sits at the top, and a shot that did not move fails instead of repeating the top.
          const moved = await page.evaluate(`((name) => {
            const heading = [...document.querySelectorAll('h1,h2,h3,h4,h5,h6,[role=heading]')]
              .find((el) => el.textContent.trim() === name && el.getClientRects().length > 0);
            if (!heading) return -1;
            let box = heading.parentElement;
            while (box && !(box.scrollHeight > box.clientHeight + 1 && /auto|scroll/.test(getComputedStyle(box).overflowY))) {
              box = box.parentElement;
            }
            const scroller = box ?? document.scrollingElement;
            const top = heading.getBoundingClientRect().top - (box ? box.getBoundingClientRect().top : 0);
            scroller.scrollTop += top - 16;
            return scroller.scrollTop;
          })(${JSON.stringify(shot.section)})`);
          if (typeof moved !== 'number' || moved <= 0)
            throw new Error(`could not scroll to the heading ${shot.section}`);
          await page.waitForTimeout(800);
        } else {
          await page.evaluate('window.scrollTo(0, 0)');
        }
        await page.mouse.move(0, 0);
        await page.evaluate('document.activeElement instanceof HTMLElement && document.activeElement.blur()');
        const file = resolve(
          values.out ? resolve(values.out) : DEFAULT_OUT,
          values.set ?? 'readme',
          `${shot.id}-${scheme}.webp`,
        );
        await mkdir(dirname(file), { recursive: true });
        await page.screenshot({ path: file, quality: 82 });
        console.log(
          `${errors.length ? 'ERRORS ' : 'ok     '} ${shot.id}-${scheme}${errors.length ? ` ${errors[0]}` : ''}`,
        );
      } catch (e) {
        console.log(`FAILED  ${shot.id}-${scheme}: ${e instanceof Error ? e.message.split('\n')[0] : e}`);
      } finally {
        await context.close();
      }
    }
  }
  await browser.close();
}

await main();
