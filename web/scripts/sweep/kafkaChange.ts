/**
 * Client quotas, Kafka Connect and the Connect endpoint of a Kafka cluster, for the screenshot sweep (change 122).
 *
 * They run against the seeded Kafka cluster that `scripts/qa-seed.sh` registers with the stack's Connect worker
 * (compose.qa-connect.yaml): quotas for user app, client id loader, both, the default for users and one address; four
 * connectors, orders-archive-sink (a secret), audit-log-source, inventory-source and payments-ledger-sink (its task
 * fails at once). `:kafka` is that cluster's id.
 *
 * A change is never applied for real: a scene that reaches the hold answers the apply itself (-stub), so one capture
 * never changes what the next one reads. A state a live stack cannot hold (a Connect worker that does not answer, a
 * broker with no quota API) is the API's own answer put in place of the live one, and the id says so.
 */
import { expect, type Page } from '@playwright/test';
import { createServer, type AddressInfo } from 'node:net';

import type { RouteSpec, Scene } from './routes.ts';
import { dialogOf, held, holdConfirm, NO_MATCH, press, settle, stubCall } from './kafka.ts';

const kafka = (rest: string) => `/clusters/:kafka/${rest}`;
const clusterIdOf = (page: Page) => new URL(page.url()).pathname.split('/')[2];

/** Fetches the real answer to GETs of a path and changes it, then reloads so the page asks again. */
async function patchGet(page: Page, path: RegExp, patch: (body: Record<string, unknown>) => unknown) {
  await page.route(
    (url) => url.pathname.startsWith('/api/') && path.test(url.pathname),
    async (route) => {
      if (route.request().method() !== 'GET') return route.fallback();
      const response = await route.fetch();
      if (!response.ok()) return route.fulfill({ response });
      return route.fulfill({ response, json: patch((await response.json()) as Record<string, unknown>) });
    },
  );
  await page.reload();
  await settle(page);
}

/** The cluster's ledger with these features not available, each with its reason and the way to turn it on. */
/** A ledger entry's remedy, as the API gives it. */
interface Remedy {
  kind: 'VERSION' | 'CONFIGURATION';
  text: string;
  snippet?: string;
  mediaType?: string;
  targetVersion?: string;
}

async function withUnavailable(
  page: Page,
  features: { id: string; label: string; reason: string; remedy: Remedy | null }[],
) {
  await patchGet(page, new RegExp(`^/api/v1/clusters/${clusterIdOf(page)}$`), (body) => {
    const ledger = body.features as { entries: Record<string, unknown>[] };
    const ids = new Set(features.map((f) => f.id));
    return {
      ...body,
      features: {
        ...ledger,
        entries: [
          ...ledger.entries.filter((e) => !ids.has(e.id as string)),
          ...features.map((f) => ({
            id: f.id,
            label: f.label,
            group: 'configuration',
            access: 'READ',
            state: 'UNAVAILABLE',
            reason: f.reason,
            remedy: f.remedy,
            nodes: [],
          })),
        ],
      },
    };
  });
}

const QUOTA_REASON = 'Needs Apache Kafka 2.6 or later: the brokers do not serve the client quota APIs.';
const QUOTA_REMEDY: Remedy = {
  kind: 'VERSION',
  text: 'Upgrade the brokers to Apache Kafka 2.6 or later.',
  targetVersion: '2.6',
};
const QUOTAS_OFF = [
  { id: 'kafka.quotas', label: 'Client quotas', reason: QUOTA_REASON, remedy: QUOTA_REMEDY },
  { id: 'kafka.quotas.manage', label: 'Change client quotas', reason: QUOTA_REASON, remedy: QUOTA_REMEDY },
];
const CONNECT_REASON = 'No Kafka Connect endpoint is registered for this cluster.';
const CONNECT_OFF = [
  { id: 'kafka.connectors', label: 'Kafka Connect', reason: CONNECT_REASON, remedy: null },
  { id: 'kafka.connectors.manage', label: 'Change Kafka Connect connectors', reason: CONNECT_REASON, remedy: null },
];
const AUTHORIZER_OFF = [
  {
    id: 'kafka.acls',
    label: 'ACLs',
    reason: 'The cluster runs without an authorizer.',
    remedy: {
      kind: 'CONFIGURATION',
      text: 'Set authorizer.class.name on every broker and restart them.',
      snippet: 'authorizer.class.name=org.apache.kafka.metadata.authorizer.StandardAuthorizer',
      mediaType: 'text/plain',
    } as Remedy,
  },
];

/**
 * Every row of a review table in the open dialog keeps the height of a row. A table squeezed into a box of its own, as at
 * 200% zoom, loses its rows while the hold below stays armed, and that is a defect, not a capture.
 */
async function rowsVisible(page: Page) {
  const rows = dialogOf(page).locator('tbody tr');
  const count = await rows.count();
  for (let i = 0; i < count; i += 1) {
    const box = await rows.nth(i).boundingBox();
    if (!box || box.height < 20) throw new Error(`review row ${i + 1} of ${count} has no room: ${JSON.stringify(box)}`);
  }
}

let silent: Promise<number> | undefined;

/** A local port that accepts a connection and never answers it. */
function silentPort(): Promise<number> {
  silent ??= new Promise((resolve) => {
    const server = createServer(() => undefined);
    server.unref();
    server.listen(0, '127.0.0.1', () => resolve((server.address() as AddressInfo).port));
  });
  return silent;
}

/**
 * A request that is never answered, so the control that sent it stays busy. It goes to a port that accepts and says
 * nothing, not held in the page: Playwright lets a held request go on to the real server when the page closes, and the
 * change would be made.
 */
async function hang(page: Page, path: RegExp) {
  const port = await silentPort();
  await page.route(
    (url) => path.test(url.pathname),
    (route) =>
      route.request().method() === 'POST'
        ? route.continue({ url: `http://127.0.0.1:${port}/unanswered` })
        : route.fallback(),
  );
}

const PROBLEMS = 'https://rahdar.dev/problems';
/** What each system says when it refuses a change, as the API gives it: the type names who refused. */
const REFUSED_BY_BROKER = {
  type: 'about:blank',
  title: 'The cluster refused the change',
  status: 502,
  detail: 'org.apache.kafka.common.errors.ClusterAuthorizationException: Cluster authorization failed.',
  brokerErrorKind: 'authorization',
  system: 'kafka-broker',
  refusedBy: 'the Kafka broker',
};
const REFUSED_BY_QUOTAS = {
  type: `${PROBLEMS}/invalid-quota`,
  title: 'The quota change is not valid',
  status: 409,
  detail: 'The Kafka cluster refused a producer rate of 512 KiB/s for User app: the entity is being deleted.',
  system: 'kafka-broker',
  refusedBy: 'the Kafka broker',
};
const REFUSED_BY_CONNECT = {
  type: `${PROBLEMS}/connect-rebalancing`,
  title: 'Kafka Connect is rebalancing',
  status: 409,
  detail: 'The Connect cluster is rebalancing; try again in a moment.',
  system: 'kafka-connect',
  refusedBy: 'the Kafka Connect worker',
};

const STALE = { type: 'about:blank', title: 'Stale', status: 412, detail: 'The quotas changed since this review.' };

/** The Change button of one quota, by its exact label ("user app" is also the start of another quota's). */
const quotaButton = (page: Page, label: string) =>
  page.getByRole('button', { name: `Change the quota of ${label[0].toUpperCase()}${label.slice(1)}`, exact: true });

/** Opens a quota's edit dialog, sets one limit and asks for the review. */
async function reviewQuota(page: Page, quota: string, limit: string, value: string) {
  await quotaButton(page, quota).dispatchEvent('click'); // the pinned header covers the first row at 200% zoom
  const dialog = dialogOf(page);
  const field = dialog.getByRole('textbox', { name: new RegExp(`^${limit}`) });
  await field.fill(value);
  await press(page, 'Review change');
  await dialogOf(page).getByRole('button', { name: 'Apply the change' }).waitFor();
  await page.waitForTimeout(800);
  await rowsVisible(page);
}

const QUOTA_SCENES: Scene[] = [
  { id: 'new-quota-dialog', act: (page) => press(page, 'New quota') },
  {
    id: 'edit-dialog',
    act: async (page) => {
      await quotaButton(page, 'user app').dispatchEvent('click'); // the pinned header covers the first row at 200% zoom
      await dialogOf(page).waitFor();
    },
  },
  {
    id: 'edit-invalid',
    act: async (page) => {
      await quotaButton(page, 'user app').dispatchEvent('click'); // the pinned header covers the first row at 200% zoom
      await dialogOf(page)
        .getByRole('textbox', { name: /^Producer byte rate/ })
        .fill('fast');
      await press(page, 'Review change');
      await page.waitForTimeout(400);
    },
  },
  { id: 'review-lowering', act: (page) => reviewQuota(page, 'user app', 'Producer byte rate', '0.5') },
  { id: 'review-removal', act: (page) => reviewQuota(page, 'user app', 'Producer byte rate', '') },
  {
    id: 'review-default-no-count',
    act: (page) => reviewQuota(page, 'default user', 'Producer byte rate', '1'),
  },
  {
    id: 'review-raising',
    act: (page) => reviewQuota(page, 'user app', 'Consumer byte rate', '4'),
  },
  {
    id: 'stale-stub',
    act: async (page) => {
      await stubCall(page, 'POST', /\/kafka\/quotas:apply$/, 412, STALE);
      await reviewQuota(page, 'user app', 'Producer byte rate', '0.5');
      await holdConfirm(page, 'Apply the change');
    },
    expectedStatus: [412],
  },
  {
    id: 'held-stub',
    act: async (page) => {
      const h = held('Change the quota of User app');
      await stubCall(page, 'POST', /\/kafka\/quotas:apply$/, h.status, h.json, h.headers);
      await reviewQuota(page, 'user app', 'Producer byte rate', '0.5');
      await holdConfirm(page, 'Apply the change');
      await page.waitForTimeout(500);
    },
  },
  {
    id: 'apply-busy',
    loading: true,
    unanswered: true,
    act: async (page) => {
      await hang(page, /\/kafka\/quotas:apply$/);
      await reviewQuota(page, 'user app', 'Producer byte rate', '0.5');
      await holdConfirm(page, 'Apply the change');
    },
  },
  {
    id: 'apply-succeeded-stub',
    act: async (page) => {
      await stubCall(page, 'POST', /\/kafka\/quotas:apply$/, 200, {
        entity: [{ type: 'user', name: 'app' }],
        label: 'user app',
        limits: { producer_byte_rate: 524288, consumer_byte_rate: 2097152 },
      });
      await reviewQuota(page, 'user app', 'Producer byte rate', '0.5');
      await holdConfirm(page, 'Apply the change');
      await page.waitForTimeout(500);
    },
  },
  {
    id: 'apply-failed-stub',
    act: async (page) => {
      await stubCall(page, 'POST', /\/kafka\/quotas:apply$/, 409, REFUSED_BY_QUOTAS);
      await reviewQuota(page, 'user app', 'Producer byte rate', '0.5');
      await holdConfirm(page, 'Apply the change');
      await page.waitForTimeout(500);
    },
    expectedStatus: [409],
  },
  {
    id: 'hold-focus',
    act: async (page) => {
      await reviewQuota(page, 'user app', 'Producer byte rate', '0.5');
      await page.keyboard.press('Shift+Tab');
      await expect(dialogOf(page).getByRole('button', { name: 'Apply the change' })).toBeFocused();
    },
  },
  {
    id: 'escape-returns-focus',
    act: async (page) => {
      const trigger = quotaButton(page, 'user app');
      await trigger.focus();
      await page.keyboard.press('Enter');
      await dialogOf(page).waitFor();
      await page.keyboard.press('Escape');
      await expect(trigger).toBeFocused();
    },
  },
  {
    id: 'unavailable-stub',
    act: (page) => withUnavailable(page, QUOTAS_OFF),
  },
];

const CONNECT_SCENES: Scene[] = [
  {
    id: 'unreachable-stub',
    act: (page) =>
      patchGet(page, /\/kafka\/connect\/connectors$/, (body) => ({
        ...body,
        reachable: false,
        reason: 'Connection refused: connect:8083.',
        lastSeenAt: new Date(Date.now() - 3_600_000).toISOString(),
        data: [],
        shown: 0,
      })),
  },
  {
    id: 'never-reached-stub',
    act: (page) =>
      patchGet(page, /\/kafka\/connect\/connectors$/, (body) => ({
        ...body,
        reachable: false,
        reason: null,
        lastSeenAt: null,
        data: [],
        shown: 0,
      })),
  },
  {
    id: 'truncated-stub',
    act: (page) => patchGet(page, /\/kafka\/connect\/connectors$/, (body) => ({ ...body, truncated: true })),
  },
  { id: 'new-connector-dialog', act: (page) => press(page, 'New connector') },
  {
    id: 'create-review',
    act: async (page) => {
      await press(page, 'New connector');
      const dialog = dialogOf(page);
      await dialog.getByRole('textbox', { name: 'Name' }).fill('qa-new-sink');
      await dialog.getByLabel('Connector class').click();
      await page
        .getByRole('option', { name: /FileStreamSinkConnector/ })
        .first()
        .click();
      await dialog.getByRole('button', { name: 'Add a setting' }).click();
      await dialog.getByRole('textbox', { name: 'Setting', exact: true }).last().fill('topics');
      await dialog.getByLabel('Value of topics').fill('orders');
      await dialog.getByRole('button', { name: 'Add a setting' }).click();
      await dialog.getByRole('textbox', { name: 'Setting', exact: true }).last().fill('connection.password');
      await dialog.getByLabel('Value of connection.password').fill('hunter2');
      await press(page, 'Review change');
      await dialogOf(page).getByRole('button', { name: 'Create connector qa-new-sink' }).waitFor();
      await page.waitForTimeout(800);
    },
  },
  {
    id: 'unavailable-stub',
    act: (page) => withUnavailable(page, CONNECT_OFF),
  },
];

/** Opens the review of a control action on a connector's page. */
const control =
  (button: string, review: string): Scene['act'] =>
  async (page) => {
    await press(page, button);
    await dialogOf(page).getByRole('button', { name: review }).waitFor();
    await page.waitForTimeout(800);
    await rowsVisible(page);
  };

const CONNECTOR_SCENES: Scene[] = [
  {
    id: 'edit-dialog',
    act: async (page) => {
      await press(page, 'Edit settings');
      await dialogOf(page).waitFor();
    },
  },
  {
    id: 'edit-review',
    act: async (page) => {
      await press(page, 'Edit settings');
      await dialogOf(page).getByLabel('Value of file').fill('/tmp/qa-renamed.out');
      await press(page, 'Review change');
      await dialogOf(page)
        .getByRole('button', { name: /^Change the settings of/ })
        .waitFor();
      await page.waitForTimeout(800);
    },
  },
  { id: 'pause-review', act: control('Pause', 'Pause connector orders-archive-sink') },
  { id: 'restart-review', act: control('Restart', 'Restart connector orders-archive-sink') },
  { id: 'delete-review', act: control('Delete', 'Delete connector orders-archive-sink') },
  {
    id: 'pause-held-stub',
    act: async (page) => {
      const h = held('Pause connector orders-archive-sink');
      await stubCall(page, 'POST', /\/connect\/connectors\/[^/]+:apply$/, h.status, h.json, h.headers);
      await control('Pause', 'Pause connector orders-archive-sink')(page);
      await holdConfirm(page, 'Pause connector orders-archive-sink');
      await page.waitForTimeout(500);
    },
  },
  {
    id: 'pause-busy',
    loading: true,
    unanswered: true,
    act: async (page) => {
      await hang(page, /\/connect\/connectors\/[^/]+:apply$/);
      await control('Pause', 'Pause connector orders-archive-sink')(page);
      await holdConfirm(page, 'Pause connector orders-archive-sink');
    },
  },
  {
    id: 'restart-succeeded-stub',
    act: async (page) => {
      await stubCall(page, 'POST', /\/connect\/connectors\/[^/]+:apply$/, 200, {
        action: 'restart',
        connector: 'orders-archive-sink',
        outcome: 'applied',
        notes: [],
      });
      await control('Restart', 'Restart connector orders-archive-sink')(page);
      await holdConfirm(page, 'Restart connector orders-archive-sink');
      await page.waitForTimeout(500);
    },
  },
  {
    id: 'restart-partial-stub',
    act: async (page) => {
      // The connector as the page reads it after the action: two tasks, one still failed. The result says the same.
      const tasks = [
        { id: 0, state: 'RUNNING', worker: 'connect:8083', trace: null },
        {
          id: 1,
          state: 'FAILED',
          worker: 'connect:8083',
          trace: 'org.apache.kafka.connect.errors.ConnectException: Cannot connect to the sink database at db:5432',
        },
      ];
      await patchGet(page, /\/connect\/connectors\/orders-archive-sink$/, (body) => ({
        ...body,
        tasksTotal: 2,
        tasksRunning: 1,
        tasksFailed: 1,
        tasks,
      }));
      await stubCall(page, 'POST', /\/connect\/connectors\/[^/]+:apply$/, 200, {
        action: 'restart',
        connector: 'orders-archive-sink',
        outcome: 'partial',
        notes: ['Task 1 is still failed: Cannot connect to the sink database at db:5432.'],
        result: { name: 'orders-archive-sink', tasks },
      });
      await control('Restart', 'Restart connector orders-archive-sink')(page);
      await holdConfirm(page, 'Restart connector orders-archive-sink');
      await page.waitForTimeout(600);
    },
  },
  {
    id: 'restart-failed-stub',
    act: async (page) => {
      await stubCall(page, 'POST', /\/connect\/connectors\/[^/]+:apply$/, 409, REFUSED_BY_CONNECT);
      await control('Restart', 'Restart connector orders-archive-sink')(page);
      await holdConfirm(page, 'Restart connector orders-archive-sink');
      await page.waitForTimeout(500);
    },
    expectedStatus: [409],
  },
  {
    id: 'hold-focus',
    act: async (page) => {
      await control('Pause', 'Pause connector orders-archive-sink')(page);
      await page.keyboard.press('Shift+Tab');
      await expect(dialogOf(page).getByRole('button', { name: 'Pause connector orders-archive-sink' })).toBeFocused();
    },
  },
  {
    id: 'escape-returns-focus',
    act: async (page) => {
      const trigger = page.getByRole('button', { name: 'Pause', exact: true });
      await trigger.focus();
      await page.keyboard.press('Enter');
      await dialogOf(page).waitFor();
      await page.keyboard.press('Escape');
      await expect(trigger).toBeFocused();
    },
  },
  {
    id: 'pause-stale-stub',
    act: async (page) => {
      await stubCall(page, 'POST', /\/connect\/connectors\/[^/]+:apply$/, 412, STALE);
      await control('Pause', 'Pause connector orders-archive-sink')(page);
      await holdConfirm(page, 'Pause connector orders-archive-sink');
    },
    expectedStatus: [412],
  },
  {
    id: 'unavailable-stub',
    act: (page) => withUnavailable(page, CONNECT_OFF),
  },
];

const FAILING_SCENES: Scene[] = [
  {
    id: 'restart-failed-review',
    act: control('Restart failed tasks', 'Restart the failed tasks of payments-ledger-sink'),
  },
  { id: 'delete-review', act: control('Delete', 'Delete connector payments-ledger-sink') },
];

const PAUSED_SCENES: Scene[] = [
  { id: 'resume-review', act: control('Resume', 'Resume connector inventory-source') },
  {
    id: 'resume-succeeded-stub',
    act: async (page) => {
      await stubCall(page, 'POST', /\/connect\/connectors\/[^/]+:apply$/, 200, {
        action: 'resume',
        connector: 'inventory-source',
        outcome: 'applied',
        notes: [],
      });
      await control('Resume', 'Resume connector inventory-source')(page);
      await holdConfirm(page, 'Resume connector inventory-source');
      await page.waitForTimeout(500);
    },
  },
  {
    id: 'resume-partial-stub',
    act: async (page) => {
      // Connect after the resume: the connector runs again, its one task failed. The page reads that, and so does the result.
      const tasks = [
        {
          id: 0,
          state: 'FAILED',
          worker: 'connect:8083',
          trace: 'org.apache.kafka.connect.errors.ConnectException: Hostname resolution failed for source-db',
        },
      ];
      // Models Connect: paused until the resume is sent, then running with the task failed.
      let resumed = false;
      await page.route(
        (url) => /\/connect\/connectors\/inventory-source$/.test(url.pathname),
        async (route) => {
          if (route.request().method() !== 'GET' || !resumed) return route.fallback();
          const response = await route.fetch();
          const body = (await response.json()) as Record<string, unknown>;
          return route.fulfill({
            response,
            json: { ...body, state: 'RUNNING', tasksTotal: 1, tasksRunning: 0, tasksFailed: 1, tasks },
          });
        },
      );
      await stubCall(page, 'POST', /\/connect\/connectors\/[^/]+:apply$/, 200, {
        action: 'resume',
        connector: 'inventory-source',
        outcome: 'partial',
        notes: ['Task 0 is still failed: Hostname resolution failed for source-db.'],
        result: { name: 'inventory-source', tasks },
      });
      // Registered after the stub, so it runs first: it notes the resume was sent, then lets the stub answer.
      await page.route(
        (url) => /\/connect\/connectors\/[^/]+:apply$/.test(url.pathname),
        async (route) => {
          resumed = true;
          return route.fallback();
        },
      );
      await control('Resume', 'Resume connector inventory-source')(page);
      await holdConfirm(page, 'Resume connector inventory-source');
      await page.waitForTimeout(600);
    },
  },
  {
    id: 'resume-failed-stub',
    act: async (page) => {
      await stubCall(page, 'POST', /\/connect\/connectors\/[^/]+:apply$/, 409, REFUSED_BY_CONNECT);
      await control('Resume', 'Resume connector inventory-source')(page);
      await holdConfirm(page, 'Resume connector inventory-source');
      await page.waitForTimeout(500);
    },
    expectedStatus: [409],
  },
];

/** A reader sees the Why? beside each disabled control and reaches it with the keyboard. */
const READER_SCENES: Scene[] = [
  {
    id: 'why-focus-open',
    act: async (page) => {
      const why = page.getByRole('button', { name: /^Why .* is unavailable$/ }).first();
      await why.focus();
      await page.keyboard.press('Shift+Tab');
      await page.keyboard.press('Tab');
      await expect(why).toBeFocused();
      await page.keyboard.press('Enter');
      await page.waitForTimeout(400);
    },
  },
];

/** Takes one of the billing service's ACLs into the changes; a narrow window leaves the button below the grid's fold. */
async function removeBilling(page: Page) {
  const button = page.getByRole('button', { name: /^Remove Allow User:billing-service/ }).first();
  // At 200% zoom the grid is about one row high and its pinned header covers the button, so the click is made on the element.
  await button.dispatchEvent('click');
}

const ACL_SCENES: Scene[] = [
  {
    // An add-only change is held too.
    id: 'add-only-hold',
    act: async (page) => {
      await press(page, 'Add an ACL');
      const dialog = dialogOf(page);
      await dialog.getByRole('textbox', { name: 'Principal' }).fill('User:qa-sweep');
      await dialog.getByRole('textbox', { name: 'Resource name' }).fill('orders');
      await press(page, 'Add to the changes');
      await press(page, 'Review changes');
      await dialogOf(page).getByRole('button', { name: 'Apply 1 change' }).waitFor();
      await page.waitForTimeout(800);
      await rowsVisible(page);
    },
  },
  {
    // The form with values that pass, and with ones that do not, each message beside its field.
    id: 'add-form-valid',
    act: async (page) => {
      await press(page, 'Add an ACL');
      const dialog = dialogOf(page);
      await dialog.getByRole('textbox', { name: 'Principal' }).fill('User:app');
      await dialog.getByRole('textbox', { name: 'Resource name' }).fill('orders');
      await dialog.getByRole('textbox', { name: 'Resource name' }).blur();
    },
  },
  {
    id: 'add-form-invalid',
    act: async (page) => {
      await press(page, 'Add an ACL');
      const dialog = dialogOf(page);
      await dialog.getByRole('textbox', { name: 'Principal' }).fill('app');
      await press(page, 'Add to the changes');
      await page.waitForTimeout(300);
    },
  },
  {
    id: 'apply-busy',
    loading: true,
    unanswered: true,
    act: async (page) => {
      await hang(page, /\/kafka\/acls:apply$/);
      await removeBilling(page);
      await press(page, 'Review changes');
      await dialogOf(page).getByRole('button', { name: 'Apply 1 change' }).waitFor();
      await holdConfirm(page, 'Apply 1 change');
    },
  },
  {
    id: 'apply-succeeded-stub',
    act: async (page) => {
      await stubCall(page, 'POST', /\/kafka\/acls:apply$/, 200, {
        added: 0,
        removed: 1,
        outcome: 'applied',
        bindings: [],
      });
      await removeBilling(page);
      await press(page, 'Review changes');
      await dialogOf(page).getByRole('button', { name: 'Apply 1 change' }).waitFor();
      await holdConfirm(page, 'Apply 1 change');
      await page.waitForTimeout(500);
    },
  },
  {
    id: 'apply-partial-stub',
    act: async (page) => {
      // The two rows taken into the review are the two the result names: one removed, one refused.
      const billing = { principal: 'User:billing-service', host: '*', permission: 'allow', pattern: 'literal' };
      await stubCall(page, 'POST', /\/kafka\/acls:apply$/, 200, {
        added: 0,
        removed: 1,
        outcome: 'partial',
        bindings: [
          {
            acl: { ...billing, operation: 'describe', resourceType: 'group', name: 'billing' },
            action: 'remove',
            outcome: 'applied',
            cause: null,
          },
          {
            acl: { ...billing, operation: 'describe', resourceType: 'topic', name: 'orders' },
            action: 'remove',
            outcome: 'failed',
            cause:
              'org.apache.kafka.common.errors.SecurityDisabledException: No Authorizer is configured on the broker.',
          },
        ],
      });
      await removeBilling(page);
      await removeBilling(page);
      await press(page, 'Review changes');
      await dialogOf(page).getByRole('button', { name: 'Apply 2 changes' }).waitFor();
      await holdConfirm(page, 'Apply 2 changes');
      await page.waitForTimeout(500);
    },
  },
  {
    id: 'apply-failed-stub',
    act: async (page) => {
      await stubCall(page, 'POST', /\/kafka\/acls:apply$/, 502, REFUSED_BY_BROKER);
      await removeBilling(page);
      await press(page, 'Review changes');
      await dialogOf(page).getByRole('button', { name: 'Apply 1 change' }).waitFor();
      await holdConfirm(page, 'Apply 1 change');
      await page.waitForTimeout(500);
    },
    expectedStatus: [502],
  },
  {
    // Keyboard: the hold button takes the focus ring, and Escape gives focus back to what opened the dialog.
    id: 'hold-focus',
    act: async (page) => {
      await removeBilling(page);
      await press(page, 'Review changes');
      await dialogOf(page).getByRole('button', { name: 'Apply 1 change' }).waitFor();
      await page.keyboard.press('Shift+Tab');
      await expect(dialogOf(page).getByRole('button', { name: 'Apply 1 change' })).toBeFocused();
    },
  },
  {
    id: 'escape-returns-focus',
    act: async (page) => {
      const trigger = page.getByRole('button', { name: 'Review changes', exact: true });
      await removeBilling(page);
      await trigger.focus();
      await page.keyboard.press('Enter');
      await dialogOf(page).waitFor();
      await page.keyboard.press('Escape');
      await expect(trigger).toBeFocused();
    },
  },
  {
    id: 'stale-stub',
    act: async (page) => {
      await stubCall(page, 'POST', /\/kafka\/acls:apply$/, 412, STALE);
      await removeBilling(page);
      await press(page, 'Review changes');
      await dialogOf(page).getByRole('button', { name: 'Apply 1 change' }).waitFor();
      await holdConfirm(page, 'Apply 1 change');
    },
    expectedStatus: [412],
  },
  {
    id: 'held-stub',
    act: async (page) => {
      const h = held('Change ACLs');
      await stubCall(page, 'POST', /\/kafka\/acls:apply$/, h.status, h.json, h.headers);
      await removeBilling(page);
      await press(page, 'Review changes');
      await dialogOf(page).getByRole('button', { name: 'Apply 1 change' }).waitFor();
      await holdConfirm(page, 'Apply 1 change');
      await page.waitForTimeout(500);
    },
  },
  {
    // A removal takes access away: the review names who loses what, and the hold is the danger one.
    id: 'review-removal',
    act: async (page) => {
      await removeBilling(page);
      await press(page, 'Review changes');
      await dialogOf(page).getByRole('button', { name: 'Apply 1 change' }).waitFor();
      await page.waitForTimeout(800);
    },
  },
  { id: 'no-authorizer-stub', act: (page) => withUnavailable(page, AUTHORIZER_OFF) },
];

const FEATURES_SCENES: Scene[] = [
  {
    // What a cluster without a quota API, a Connect endpoint or an authorizer lists, with the reason and the remedy.
    id: 'unavailable-stub',
    act: (page) => withUnavailable(page, [...QUOTAS_OFF, ...CONNECT_OFF, ...AUTHORIZER_OFF]),
  },
];

const SETTINGS_SCENES: Scene[] = [
  {
    id: 'connect-fields',
    act: async (page) => {
      await page.getByRole('textbox', { name: 'Kafka Connect URL' }).scrollIntoViewIfNeeded();
      await page.waitForTimeout(300);
    },
  },
  {
    id: 'connect-url-invalid',
    act: async (page) => {
      const url = page.getByRole('textbox', { name: 'Kafka Connect URL' });
      await url.fill('ftp://connect');
      await press(page, 'Check connection');
      await page.waitForTimeout(500);
    },
  },
  {
    id: 'connect-removed',
    act: async (page) => {
      await press(page, 'Remove the Connect endpoint');
      await page.waitForTimeout(300);
    },
  },
];

export const KAFKA_CHANGE_ROUTES: RouteSpec[] = [
  // The read-only account with the data loaded: its controls visible and disabled, the reason one key away.
  { area: 'kafka-reader', id: 'quotas-reader', path: kafka('kafka/quotas'), auth: 'reader', scenes: READER_SCENES },
  { area: 'kafka-reader', id: 'acls-reader', path: kafka('kafka/acls'), auth: 'reader', scenes: READER_SCENES },
  { area: 'kafka-reader', id: 'connect-reader', path: kafka('kafka/connect'), auth: 'reader', scenes: READER_SCENES },
  {
    area: 'kafka-reader',
    id: 'connector-reader',
    path: kafka('kafka/connect/orders-archive-sink'),
    auth: 'reader',
    scenes: READER_SCENES,
  },
  {
    area: 'kafka-acls',
    id: 'acls-change',
    path: kafka('kafka/acls'),
    data: [{ path: kafka('kafka/acls'), empty: { data: [], pageSize: 100, hasNext: false, next: null } }],
    filter: '?principal=' + NO_MATCH,
    scenes: ACL_SCENES,
    forbidden: true,
    strictForbidden: true,
  },
  {
    area: 'kafka-change',
    id: 'quotas',
    path: kafka('kafka/quotas'),
    data: [{ path: kafka('kafka/quotas'), empty: { data: [], truncated: false } }],
    filter: '?name=' + NO_MATCH,
    forbidden: true,
    strictForbidden: true,
    scenes: QUOTA_SCENES,
  },
  {
    area: 'kafka-connect',
    id: 'connect',
    path: kafka('kafka/connect'),
    data: [
      {
        path: kafka('kafka/connect/connectors'),
        empty: { reachable: true, reason: null, lastSeenAt: null, data: [], truncated: false, shown: 0 },
      },
    ],
    filter: '?q=' + NO_MATCH,
    forbidden: true,
    strictForbidden: true,
    scenes: CONNECT_SCENES,
  },
  {
    area: 'kafka-connect',
    id: 'connector-sink',
    path: kafka('kafka/connect/orders-archive-sink'),
    forbidden: true,
    strictForbidden: true,
    scenes: CONNECTOR_SCENES,
  },
  {
    area: 'kafka-connect',
    id: 'connector-failing',
    path: kafka('kafka/connect/payments-ledger-sink'),
    scenes: FAILING_SCENES,
  },
  {
    area: 'kafka-connect',
    id: 'connector-paused',
    path: kafka('kafka/connect/inventory-source'),
    scenes: PAUSED_SCENES,
  },
  {
    area: 'kafka-change',
    id: 'supported-features',
    path: kafka('settings?tab=supported-features'),
    scenes: FEATURES_SCENES,
  },
  {
    area: 'kafka-connect',
    id: 'connection-connect',
    path: kafka('settings?tab=clusters-connection'),
    forbidden: true,
    strictForbidden: true,
    scenes: SETTINGS_SCENES,
  },
];
