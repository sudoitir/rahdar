/**
 * Registering an ActiveMQ Classic cluster, every state of the one add-a-cluster form, and a Classic cluster's own
 * pages, for the screenshot sweep (task 3.2 of 103-activemq-classic-in-rahdar).
 *
 * Every route has the area `activemq`, so `--only activemq --states scenes,forbidden` takes just these captures.
 * They need a stack whose Rahdar loads the Classic driver; the cluster they register is never saved.
 *
 * The check a live stack cannot give (a pair whose nodes both serve, a node that does not answer, an address the
 * endpoint policy refuses, a registration the server fails) is the API's own answer put in place of the live one with
 * `page.route`, and the capture says so in its id (`-stub`): the page is the real one, the answer is not. The two
 * Classic pages (Supported features, a browse bounded by the broker) fetch the real answer and change only what makes
 * the cluster Classic, so everything else on them is the seed's.
 */
import type { Page } from '@playwright/test';

import { exact, press, settle } from './kafka.ts';
import type { RouteSpec, Scene } from './routes.ts';

const NODE_A = { name: 'broker-a', openwire: 'tcp://classic-a:61616', jolokia: 'http://classic-a:8161/api/jolokia' };
const NODE_B = { name: 'broker-b', openwire: 'tcp://classic-b:61616', jolokia: 'http://classic-b:8161/api/jolokia' };

const textbox = (page: Page, name: string) => page.getByRole('textbox', { name, exact: true });

async function fillNode(page: Page, n: number, node: typeof NODE_A) {
  await textbox(page, `Node ${n} name`).fill(node.name);
  await textbox(page, `Node ${n} OpenWire URL`).fill(node.openwire);
  await textbox(page, `Node ${n} Jolokia URL`).fill(node.jolokia);
}

/** Two declared nodes, as a shared-store pair is registered. */
async function fillPair(page: Page) {
  await fillNode(page, 1, NODE_A);
  await press(page, 'Add a node');
  await fillNode(page, 2, NODE_B);
}

const runCheck = async (page: Page) => {
  await press(page, 'Check connection');
  await page.waitForTimeout(800);
};

// ── What the API answers ──────────────────────────────────────────────────────────────────────────────────────────

const feature = (id: string, label: string, state: string, over: Record<string, unknown> = {}) => ({
  id,
  label,
  group: 'messaging',
  access: 'READ',
  state,
  reason: '',
  nodes: [],
  ...over,
});

/** What a Classic cluster will, will not and may not yet offer: each verdict the preview groups by. */
const FEATURES = [
  feature('messages.browse', 'Browse messages', 'AVAILABLE'),
  feature('messages.send', 'Send a message', 'AVAILABLE', { access: 'WRITE' }),
  feature('resources.queues', 'Queues and topics', 'AVAILABLE', { group: 'resources' }),
  feature('messages.expire', 'Expire a message', 'UNAVAILABLE', {
    access: 'WRITE',
    reason: 'ActiveMQ Classic has no way to expire a message by hand.',
    remedy: null,
  }),
  feature('configuration.limits', 'Change a queue limit', 'UNAVAILABLE', {
    group: 'configuration',
    access: 'WRITE',
    reason: 'The account may not change broker settings.',
    remedy: {
      kind: 'CREDENTIALS',
      text: 'Give the account the admin role in jetty-realm.properties, then check again.',
      snippet: null,
    },
  }),
  feature('messages.browse-more', 'Browse past the first 400 messages', 'UNAVAILABLE', {
    reason: 'The broker bounds a browse to 400 messages.',
    remedy: {
      kind: 'CONFIGURATION',
      text: 'Raise maxBrowsePageSize for the queue in activemq.xml.',
      snippet: '<policyEntry queue=">" maxBrowsePageSize="2000"/>',
      mediaType: 'application/xml',
    },
  }),
  feature('observe.latency', 'Message latency', 'UNKNOWN', {
    group: 'observe',
    reason: 'It is measured once a message has moved.',
  }),
  feature('messaging.redrive', 'Re-drive dead letters', 'UNKNOWN', {
    access: 'WRITE',
    reason: 'Not tried yet: Rahdar has not changed this broker.',
  }),
];

const node = (name: string, over: Record<string, unknown> = {}) => ({
  id: name,
  address: `http://classic-${name.slice(-1)}:8161/api/jolokia`,
  functions: ['BROKER'],
  outcome: 'OK',
  cause: null,
  message: null,
  version: { text: '5.18.3', support: 'SUPPORTED' },
  serving: 'STANDBY',
  ...over,
});

/** A connection check of a Classic pair as the API answers one: a node serving and one on standby. */
function checkOf(over: Record<string, unknown> = {}) {
  return {
    system: 'activemq',
    version: { text: '5.18.3', exact: true },
    supported: true,
    clusterId: null,
    alreadyRegistered: null,
    nodes: [node('broker-a', { serving: 'ACTIVE' }), node('broker-b')],
    quorum: null,
    access: [],
    failure: null,
    contributions: {},
    features: FEATURES,
    ...over,
  };
}

const problem = (type: string, title: string, detail: string, status: number, more: Record<string, unknown> = {}) => ({
  type: `https://rahdar.dev/problems/${type}`,
  title,
  detail,
  status,
  ...more,
});

// ── Stubs ─────────────────────────────────────────────────────────────────────────────────────────────────────────

const isDry = (url: URL) => url.pathname === '/api/v1/clusters' && url.searchParams.get('dryRun') === 'true';
const isSave = (url: URL) => url.pathname === '/api/v1/clusters' && url.searchParams.get('dryRun') !== 'true';

/** Answers the next dry runs of a registration with a status and a body. */
const stubCheck = (page: Page, json: unknown, status = 200) =>
  page.route(isDry, (route) =>
    route.fulfill({ status, contentType: status >= 400 ? 'application/problem+json' : 'application/json', json }),
  );

/** Never answers a dry run, so the check stays in flight. */
const hangCheck = (page: Page) => page.route(isDry, () => undefined);

/** Answers the registration itself, not its dry run. */
const stubSave = (page: Page, json: unknown, status: number) =>
  page.route(isSave, (route) =>
    route.request().method() === 'POST'
      ? route.fulfill({ status, contentType: 'application/problem+json', json })
      : route.fallback(),
  );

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

/** A form with a pair declared and a check that passed, ready for the registration to be pressed. */
async function checked(page: Page, check: unknown = checkOf()) {
  await stubCheck(page, check);
  await fillPair(page);
  await runCheck(page);
}

// ── The form ──────────────────────────────────────────────────────────────────────────────────────────────────────

const REGISTER_CLASSIC_SCENES: Scene[] = [
  { id: 'two-nodes-declared', act: fillPair },
  {
    // Every message at once: a press on an empty form names each field and takes the first into focus.
    id: 'invalid-fields',
    act: (page) => press(page, 'Check connection'),
  },
  {
    id: 'openwire-wrong-scheme',
    act: async (page) => {
      await textbox(page, 'Node 1 OpenWire URL').fill('http://classic-a:61616');
      await textbox(page, 'Node 1 OpenWire URL').blur();
    },
  },
  {
    id: 'plaintext-account-warning',
    act: async (page) => {
      await fillNode(page, 1, NODE_A);
      await exact(page, 'User name').fill('admin');
    },
  },
  {
    id: 'encrypted-with-tls-bundle',
    act: async (page) => {
      await fillNode(page, 1, {
        name: 'broker-a',
        openwire: 'ssl://classic-a:61617',
        jolokia: 'https://classic-a:8162/api/jolokia',
      });
      await exact(page, 'User name').fill('admin');
      await exact(page, 'Password').fill('secret');
    },
  },
  {
    id: 'watch-interval-open',
    act: (page) => page.getByRole('button', { name: 'Advanced: watch interval' }).click(),
  },
  {
    id: 'eight-nodes',
    act: async (page) => {
      for (let i = 0; i < 7; i++) await press(page, 'Add a node');
    },
  },
  {
    id: 'check-loading-stub',
    loading: true,
    act: async (page) => {
      await hangCheck(page);
      await fillPair(page);
      await press(page, 'Check connection');
      await page.waitForTimeout(600);
    },
  },
  {
    // One node serves and one stands by; what will light up, what will not and why, and what is not known yet.
    id: 'check-passed-stub',
    act: (page) => checked(page),
  },
  {
    id: 'check-failed-stub',
    act: (page) =>
      checked(
        page,
        checkOf({
          nodes: [],
          version: null,
          supported: false,
          features: [],
          failure: {
            cause: 'AUTHENTICATION',
            message: 'broker-a answered 401 to the Jolokia account.',
            next: 'Check the user name and the password, then check again.',
          },
        }),
      ),
  },
  {
    // One node did not answer: the pair registers, shown degraded, and the check says which and why.
    id: 'partly-reached-stub',
    act: (page) =>
      checked(
        page,
        checkOf({
          nodes: [
            node('broker-a', { serving: 'ACTIVE' }),
            node('broker-b', {
              outcome: 'UNREACHABLE',
              cause: 'REFUSED',
              message: 'Connection refused',
              version: null,
              serving: 'UNKNOWN',
            }),
          ],
        }),
      ),
  },
  {
    id: 'two-serving-stub',
    act: (page) =>
      checked(
        page,
        checkOf({
          nodes: [node('broker-a', { serving: 'ACTIVE' }), node('broker-b', { serving: 'ACTIVE' })],
          features: [],
          failure: {
            cause: 'two-serving',
            message: 'broker-a and broker-b both answer as the live broker of one store.',
            next: 'Stop one of them, then check again.',
          },
        }),
      ),
  },
  {
    // The endpoint policy refused the second node's Jolokia address: the message sits on that field.
    id: 'endpoint-refused-stub',
    expectedStatus: [422],
    act: async (page) => {
      await stubCheck(
        page,
        problem(
          'endpoint-refused',
          'This address is not allowed',
          'classic-b resolves to a link-local address, so Rahdar will not connect to it.',
          422,
          { field: 'nodes[1].jolokiaUrl', rule: 'link-local' },
        ),
        422,
      );
      await fillPair(page);
      await runCheck(page);
    },
  },
  {
    id: 'save-error-stub',
    expectedStatus: [500],
    act: async (page) => {
      await stubSave(
        page,
        problem('internal-error', 'Something broke', 'The cluster could not be stored. Try again.', 500),
        500,
      );
      await checked(page);
      await press(page, 'Register cluster');
      await page.waitForTimeout(800);
    },
  },
  {
    // The pair went live on both nodes between the check and the registration.
    id: 'save-refused-two-serving-stub',
    expectedStatus: [409],
    act: async (page) => {
      await stubSave(
        page,
        problem(
          'two-serving-nodes',
          'Two nodes serve one store',
          'broker-a and broker-b both serve, so the cluster was not registered.',
          409,
        ),
        409,
      );
      await checked(page);
      await press(page, 'Register cluster');
      await page.waitForTimeout(800);
    },
  },
];

// ── A Classic cluster's own pages ─────────────────────────────────────────────────────────────────────────────────

const clusterIdOf = (page: Page) => new URL(page.url()).pathname.split('/')[2];

const CLASSIC_SCENES: Scene[] = [
  {
    // The list a Classic cluster gets: what it has, what it cannot with the reason and how to turn it on, what is unknown.
    id: 'classic-features-stub',
    act: async (page) => {
      await patchGet(page, new RegExp(`^/api/v1/clusters/${clusterIdOf(page)}$`), (body) => ({
        ...body,
        system: { ...(body.system as object), id: 'activemq', name: 'Apache ActiveMQ Classic' },
        features: {
          ...(body.features as object),
          entries: FEATURES.map((entry) => ({ ...entry, label: entry.label })),
          pending: false,
          stale: false,
        },
      }));
    },
  },
];

const BROWSE_SCENES: Scene[] = [
  {
    // The broker bounded the browse: the page says it is a window, names the limit and the setting that widens it.
    id: 'browse-window-stub',
    act: (page) =>
      patchGet(page, /^\/api\/v1\/clusters\/[^/]+\/resources\/artemis\.queue\/[^/]+\/messages$/, (body) => ({
        ...body,
        bound: {
          reason: 'ActiveMQ Classic returns at most 400 messages of a browse, so this page shows the first 400.',
          remedy: {
            kind: 'CONFIGURATION',
            text: 'Raise maxBrowsePageSize for the queue in activemq.xml to widen the window.',
            snippet: '<policyEntry queue=">" maxBrowsePageSize="2000"/>',
            mediaType: 'application/xml',
          },
        },
      })),
  },
];

/** ActiveMQ Classic: its registration form in every state, and the Classic-only parts of a cluster's pages. */
export const ACTIVEMQ_ROUTES: RouteSpec[] = [
  {
    area: 'activemq',
    id: 'register-activemq',
    path: '/clusters/new?system=activemq',
    // Someone without cluster:write: the form stays, Register is disabled and says why.
    forbidden: true,
    scenes: REGISTER_CLASSIC_SCENES,
  },
  {
    area: 'activemq',
    id: 'activemq-supported-features',
    path: '/clusters/:cluster/settings?tab=supported-features',
    scenes: CLASSIC_SCENES,
  },
  {
    area: 'activemq',
    id: 'activemq-browse-window',
    path: '/clusters/:cluster/subscriptions/DLQ/messages',
    scenes: BROWSE_SCENES,
  },
];
