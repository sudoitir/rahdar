/**
 * The Kafka cluster's routes and the states of registering one, for the screenshot sweep (task 6.2 of 19e4-kafka).
 *
 * They run against the Kafka cluster that `scripts/qa-seed.sh` (or demo-seed.sh) registers and seeds
 * with `scripts/lib/kafka-seed.sh`: topics orders, payments, inventory, audit-log and customer-state (compacted,
 * one key a tombstone); groups billing (active), analytics (empty, far behind), reporting (empty, a little
 * behind), fulfilment (a share group) and state-reader (on the compacted topic); ACLs; a transaction left open;
 * and a group and a topic with 200-character names. `:kafka` is that cluster's id.
 *
 * Most states are real. A few a live stack cannot hold, a broker whose certificate is refused or a cluster
 * with no authoriser or a ZooKeeper quorum, are the API's own answer put in place of the live one with
 * `page.route`, and the capture says so in its id (`-stub`): the page is the real one, the answer is not.
 */
import type { Page } from '@playwright/test';

import { CLUSTERS } from '../estate.ts';
import type { DataCall, RouteSpec, Scene } from './routes.ts';

export const NO_MATCH = 'zz-nothing-matches-this';
const kafka = (rest: string) => `/clusters/:kafka/${rest}`;

export const exact = (page: Page, label: string) => page.getByLabel(label, { exact: true });
export const press = (page: Page, name: string) => page.getByRole('button', { name, exact: true }).click();

/** Clicks a control that may sit under the sticky header or below the first screen of a grid. */
export async function clickShown(page: Page, name: string) {
  const button = page.getByRole('button', { name }).first();
  await button.scrollIntoViewIfNeeded();
  await button.click();
}
export const dialogOf = (page: Page) => page.getByRole('dialog');

/** Opens the menu over a subscription's messages, and presses the item of this name in it when one is given. */
async function pressAction(page: Page, name?: string) {
  await press(page, 'Actions');
  await page.getByRole('menu', { name: 'Actions' }).waitFor();
  if (name) await page.getByRole('menuitem', { name }).click();
}

/** Opens the produce dialog of the topic's message page. */
const openProduce = async (page: Page) => {
  await press(page, 'Produce');
  await dialogOf(page).waitFor();
};

/** Types a record's value and asks for its preview, which is drawn before the capture. */
const previewRecord = async (page: Page) => {
  await dialogOf(page).getByRole('textbox', { name: 'Value content' }).fill('{"order":1042}');
  await press(page, 'Preview');
  await dialogOf(page).getByRole('group', { name: 'Record preview' }).waitFor();
  await page.waitForTimeout(300);
};

/** The seeded subscriptions the browse and purge captures open: a group on a topic is addressed by its whole id. */
const subscription = (group: string, topic: string) => encodeURIComponent(`kafka.group-topic/${group}/${topic}`);

/** The estate with a second Kafka cluster nobody answers for, put into the overview on the real page. */
export const ESTATE_UNREACHABLE_SCENES: Scene[] = [
  {
    id: 'unreachable-kafka-cluster-stub',
    act: async (page) => {
      await page.route(
        (url) => url.pathname === '/api/v1/estate/overview',
        async (route) => {
          if (route.request().method() !== 'GET') return route.fallback();
          const response = await route.fetch();
          const body = (await response.json()) as {
            totals: { clusters: number };
            systems: { system: { id: string; name: string }; clusters: Record<string, unknown>[] }[];
            partial: boolean;
            partialReasons: string[];
            attention: { items: Record<string, unknown>[]; truncated: number };
          };
          const down = {
            id: '00000000-0000-0000-0000-0000000000d4',
            name: `${CLUSTERS.kafka}-dr`,
            environmentId: null,
            health: 'UNKNOWN',
            healthCause: 'No broker has answered.',
            healthNotes: ['No broker has answered.'],
            healthNotesTruncated: 0,
            reachability: 'NEVER_CONTACTED',
            lastSeenAt: null,
            freshness: { asOf: null, state: 'UNAVAILABLE', reason: 'Nothing has been read from this cluster.' },
            nodes: { total: 3, reachable: 0 },
            backlog: { value: null, accuracy: 'UNAVAILABLE', reason: 'The cluster has never answered.' },
            inFlight: { value: null, accuracy: 'UNAVAILABLE', reason: 'The cluster has never answered.' },
            consumers: null,
            subscriptions: 0,
            rate: {
              state: 'UNAVAILABLE',
              reason: 'The cluster has never answered.',
              windowSeconds: 3600,
              stepSeconds: 300,
              points: [],
            },
            deadLetters: { state: 'NOT_APPLICABLE', count: null, reason: 'Kafka has no dead-letter destinations.' },
            firingAlerts: 0,
          };
          // What the server says of a cluster that has never answered: an attention entry, as well as the row.
          const unreachable = {
            kind: 'CLUSTER_UNREACHABLE',
            severity: 'critical',
            clusterId: down.id,
            clusterName: down.name,
            subject: down.name,
            words: 'Unreachable: no broker has answered yet.',
            since: null,
            target: { view: 'cluster', id: down.id },
          };
          const kafka = body.systems.find((s) => s.system.id === 'kafka');
          if (kafka) kafka.clusters.push(down);
          else body.systems.push({ system: { id: 'kafka', name: 'Apache Kafka' }, clusters: [down] });
          return route.fulfill({
            response,
            json: {
              ...body,
              totals: { ...body.totals, clusters: body.totals.clusters + 1 },
              partial: true,
              partialReasons: [...body.partialReasons, `${CLUSTERS.kafka}-dr has never answered.`],
              attention: { ...body.attention, items: [unreachable, ...body.attention.items] },
            },
          });
        },
      );
      await page.reload();
      await page.waitForTimeout(800);
    },
  },
];
/** The 200-character names `kafka-seed.sh` builds. */
const LONG_GROUP = `qa.${Array.from({ length: 8 }, (_, i) => `consumer-group-segment-${String(i + 1).padStart(2, '0')}.`).join('')}terminal`;

/** Waits for what a stub or an action changed to show. */
export const settle = (page: Page) => page.waitForTimeout(500);

/** Answers GETs of a path with a body, then reloads so the page asks again. */
export async function stubGet(page: Page, path: RegExp, body: unknown) {
  await page.route(
    // Only the API: a path such as /dead-letters is also the page's own address, and answering that is a JSON page.
    (url) => url.pathname.startsWith('/api/') && path.test(url.pathname),
    (route) =>
      route.request().method() === 'GET'
        ? route.fulfill({ status: 200, contentType: 'application/json', json: body })
        : route.fallback(),
  );
  await page.reload();
  await settle(page);
}

/** Answers a method on a path with a status and a body, on the real page; the rest of its calls are untouched. */
export async function stubCall(
  page: Page,
  method: 'GET' | 'POST' | 'PUT' | 'DELETE',
  path: RegExp,
  status: number,
  json: unknown,
  headers: Record<string, string> = {},
  when: (url: URL) => boolean = () => true,
) {
  await page.route(
    (url) => path.test(url.pathname) && when(url),
    (route) =>
      route.request().method() === method
        ? route.fulfill({
            status,
            contentType: status >= 400 ? 'application/problem+json' : 'application/json',
            headers,
            json,
          })
        : route.fallback(),
  );
}

export const isDryRun = (url: URL) => url.searchParams.get('dryRun') === 'true';
export const isRun = (url: URL) => !isDryRun(url);

/** What the server says of an operation it held for approval: a 202 whose header names the request. */
export const held = (summary: string) => ({
  status: 202,
  headers: { 'X-Rahdar-Held-Operation': '00000000-0000-0000-0000-00000000a11d' },
  json: {
    heldOperation: {
      id: '00000000-0000-0000-0000-00000000a11d',
      summary,
      expiresAt: new Date(Date.now() + 86_400_000).toISOString(),
      link: '/api/v1/held-operations/00000000-0000-0000-0000-00000000a11d',
    },
  },
});

/** Presses and holds the confirmation until it fills, as a person does. */
export async function holdConfirm(page: Page, name: string) {
  const button = dialogOf(page).getByRole('button', { name });
  await button.hover();
  await page.mouse.down();
  await page.waitForTimeout(1900);
  await page.mouse.up();
  await page.waitForTimeout(800);
}

// ── Registration ──────────────────────────────────────────────────────────────────────────────────────────────────

/** A connection check as the API answers one, for the outcomes a live stack cannot produce. */
function checkOf(over: Record<string, unknown> = {}) {
  return {
    system: 'kafka',
    version: { text: 'at least 3.5', mode: 'KRaft', exact: false },
    supported: true,
    clusterId: 'Mk3OEYBSD34fcwNTJENDM2Qk',
    alreadyRegistered: null,
    nodes: [
      { id: '1', address: 'kafka-1:9092', functions: ['BROKER', 'CONTROLLER'], outcome: 'OK' },
      { id: '2', address: 'kafka-2:9092', functions: ['BROKER', 'CONTROLLER'], outcome: 'OK' },
      { id: '3', address: 'kafka-3:9092', functions: ['BROKER', 'CONTROLLER'], outcome: 'OK' },
    ],
    quorum: { available: true, leader: '1', voters: 3 },
    access: [
      { capability: 'Describe the cluster', status: 'AVAILABLE', reason: 'The account may describe the cluster.' },
    ],
    failure: null,
    contributions: {},
    features: [],
    ...over,
  };
}

const failure = (cause: string, message: string, next: string) =>
  checkOf({ nodes: [], quorum: null, version: null, supported: false, failure: { cause, message, next } });

/** Answers the next dry run of a registration with `check`. */
async function stubCheck(page: Page, check: unknown) {
  await page.route(
    (url) => url.pathname === '/api/v1/clusters' && url.searchParams.get('dryRun') === 'true',
    (route) => route.fulfill({ status: 200, contentType: 'application/json', json: check }),
  );
}

async function bootstrap(page: Page, servers: string) {
  await exact(page, 'Bootstrap servers').fill(servers);
  await exact(page, 'Bootstrap servers').blur();
}

async function chooseProtocol(page: Page, name: string) {
  await page.getByRole('combobox', { name: 'Security protocol' }).click();
  await page.getByRole('option', { name, exact: true }).click();
}

async function runCheck(page: Page) {
  await press(page, 'Check connection');
  await page.waitForTimeout(800);
}

/** A stubbed outcome: the form filled with a server the stack has, the check answered with `check`. */
const stubbed = (id: string, check: unknown): Scene => ({
  id,
  act: async (page) => {
    await stubCheck(page, check);
    await bootstrap(page, 'kafka-1:9092');
    await runCheck(page);
  },
});

/** Registering a Kafka cluster: the form, each outcome of the check, and the refusals before it. */
const REGISTER_KAFKA_SCENES: Scene[] = [
  { id: 'servers-as-entries', act: (page) => bootstrap(page, 'kafka-1:9092, kafka-2 kafka-3:9093') },
  {
    id: 'server-with-scheme',
    act: async (page) => {
      await bootstrap(page, 'PLAINTEXT://kafka-1:9092');
      await press(page, 'Check connection');
    },
  },
  {
    id: 'sasl-fields',
    act: async (page) => {
      await chooseProtocol(page, 'SASL over TLS');
      await page.getByRole('combobox', { name: 'SASL mechanism' }).click();
      await page.getByRole('option', { name: 'SCRAM-SHA-512' }).click();
    },
  },
  { id: 'sasl-plaintext-warning', act: (page) => chooseProtocol(page, 'SASL over plaintext') },
  {
    id: 'password-without-username',
    act: async (page) => {
      await chooseProtocol(page, 'SASL over TLS');
      await page.getByRole('combobox', { name: 'SASL mechanism' }).click();
      await page.getByRole('option', { name: 'PLAIN' }).click();
      await exact(page, 'Password').fill('secret');
      await exact(page, 'Password').blur();
      await press(page, 'Check connection');
    },
  },
  { id: 'advanced-client-id', act: (page) => page.getByRole('button', { name: /Advanced: client id/ }).click() },
  // Real: the brokers are on this stack.
  {
    id: 'already-registered',
    act: async (page) => {
      await bootstrap(page, 'kafka-1:9092');
      await runCheck(page);
    },
  },
  {
    id: 'cause-dns',
    act: async (page) => {
      await bootstrap(page, 'no-such-host.invalid:9092');
      await runCheck(page);
    },
  },
  {
    id: 'cause-refused',
    act: async (page) => {
      await bootstrap(page, 'kafka-1:9999');
      await runCheck(page);
    },
  },
  stubbed('checked-stub', checkOf()),
  stubbed(
    'partial-reach-stub',
    checkOf({
      nodes: [
        { id: '1', address: 'kafka-1:9092', functions: ['BROKER'], outcome: 'OK' },
        {
          id: '2',
          address: 'internal-kafka-2.cluster.local:9092',
          functions: ['BROKER'],
          outcome: 'UNREACHABLE',
          cause: 'DNS',
          message: 'unknown host',
        },
      ],
    }),
  ),
  stubbed(
    'zookeeper-stub',
    checkOf({
      version: { text: 'at least 3.5', mode: 'ZooKeeper', exact: false },
      quorum: { available: false, reason: 'The cluster runs ZooKeeper.' },
      access: [
        { capability: 'Describe the cluster', status: 'AVAILABLE', reason: 'ok' },
        {
          capability: 'Read consumer group offsets',
          status: 'UNAVAILABLE',
          reason: 'The account may not describe groups.',
          remedy: {
            text: 'Grant Describe on groups',
            snippet: 'kafka-acls.sh --add --operation Describe --group "*"',
            mediaType: 'text/x-shellscript',
          },
        },
      ],
    }),
  ),
  stubbed(
    'cause-timeout-stub',
    failure(
      'TIMEOUT',
      'kafka-1:9092 did not answer within 30 seconds.',
      'Check the network path from Rahdar, and any firewall in between.',
    ),
  ),
  stubbed(
    'cause-tls-stub',
    failure(
      'TLS',
      'The broker presented a certificate for kafka.internal, not kafka-1.',
      'Give a TLS bundle that trusts it and check the name it carries.',
    ),
  ),
  stubbed(
    'cause-authentication-stub',
    failure(
      'AUTHENTICATION',
      'The broker rejected the SCRAM credentials.',
      'Check the mechanism, the username and the password.',
    ),
  ),
  stubbed(
    'cause-authorization-stub',
    failure(
      'AUTHORIZATION',
      'The account was accepted but may not describe the cluster.',
      'Grant Describe on the cluster to the account.',
    ),
  ),
  stubbed(
    'cause-unsupported-version-stub',
    failure('UNSUPPORTED_VERSION', 'The cluster runs Kafka 2.6.', 'Rahdar supports Kafka 2.8 and later.'),
  ),
];

/** Registration, outside any cluster: the system choice, each system's form and the outcomes. */
export const REGISTRATION_ROUTES: RouteSpec[] = [
  {
    area: 'onboarding',
    id: 'register-choose',
    path: '/clusters/new',
    data: [{ path: '/systems', empty: { data: [], page: 1, pageSize: 50, count: 0, hasNext: false } }],
  },
  { area: 'onboarding', id: 'register-kafka', path: '/clusters/new?system=kafka', scenes: REGISTER_KAFKA_SCENES },
  { area: 'onboarding', id: 'register-unknown-system', path: '/clusters/new?system=no-such-system' },
];

// ── Kafka screens ─────────────────────────────────────────────────────────────────────────────────────────────────

/** A list read by cursor with nothing in it. */
const EMPTY_PAGE = { data: [], pageSize: 100, hasNext: false, next: null };

const GROUPS_EMPTY: DataCall = { path: kafka('kafka/groups'), empty: EMPTY_PAGE };

async function openReset(page: Page) {
  await page.getByRole('link', { name: 'Reset offsets…' }).click();
  await page.getByRole('combobox', { name: 'Move to' }).waitFor();
}

async function resetTo(page: Page, target: string) {
  await openReset(page);
  await page.getByRole('combobox', { name: 'Move to' }).click();
  await page.getByRole('option', { name: target }).click();
  await page.waitForTimeout(1200);
}

const previewReset = (page: Page) => resetTo(page, 'The earliest offset');

const HANGING_FOUND = {
  data: [
    {
      id: 'kafka.hanging-transaction/orders/0/4711',
      topic: 'orders',
      partition: 0,
      producerId: 4711,
      producerEpoch: 3,
      startOffset: 120,
      recordsHeldBack: 842,
      ageMs: 540_000,
      verdict: 'HANGING',
    },
    {
      id: 'kafka.hanging-transaction/payments/2/9',
      topic: 'payments',
      partition: 2,
      producerId: 9,
      producerEpoch: null,
      startOffset: null,
      recordsHeldBack: null,
      ageMs: null,
      verdict: 'MAY_BE_RUNNING',
      reason:
        "The cluster's account may not describe every transactional id. Grant it Describe on every transactional id (TransactionalId *), remove any rule that denies it some, then find again.",
    },
  ],
  pageSize: 100,
  hasNext: false,
  next: null,
};

const RESET_PREVIEW = {
  partitions: [
    { topic: 'orders', partition: 0, current: 120, next: 0, skipped: 0, reread: 120 },
    { topic: 'orders', partition: 1, current: 90, next: 0, skipped: 0, reread: 90 },
  ],
  members: [],
  blocked: null,
  etag: 'qa-etag',
};

const RESET_SCENES: Scene[] = [
  {
    id: 'reset-held-stub',
    act: async (page) => {
      const answer = held(`Reset the offsets of analytics on ${CLUSTERS.kafka}`);
      await stubCall(page, 'POST', /\/offsets:preview$/, 200, RESET_PREVIEW);
      await stubCall(page, 'POST', /\/offsets:reset$/, answer.status, answer.json, answer.headers);
      await previewReset(page);
      await holdConfirm(page, 'Reset 2 partitions');
    },
  },
  {
    id: 'reset-stale-stub',
    act: async (page) => {
      await stubCall(page, 'POST', /\/offsets:preview$/, 200, RESET_PREVIEW);
      await stubCall(page, 'POST', /\/offsets:reset$/, 412, {
        title: 'Precondition failed',
        status: 412,
        detail: 'The group changed.',
      });
      await previewReset(page);
      await holdConfirm(page, 'Reset 2 partitions');
    },
    expectedStatus: [412],
  },
  {
    // The reset moved one topic and stopped at the next: which moved, which did not, and why.
    id: 'reset-partial-stub',
    act: async (page) => {
      await stubCall(page, 'POST', /\/offsets:preview$/, 200, RESET_PREVIEW);
      await stubCall(page, 'POST', /\/offsets:reset$/, 200, {
        partitions: RESET_PREVIEW.partitions,
        moved: 2,
        movedTopics: ['orders'],
        notMovedTopics: ['payments'],
        failure: 'The group coordinator moved while the offsets of payments were being written.',
      });
      await previewReset(page);
      await holdConfirm(page, 'Reset 2 partitions');
    },
  },
  {
    // The reset to the end of the log: what the group would skip, the case a lagging group is reset for.
    id: 'reset-preview-latest',
    act: (page) => resetTo(page, 'The latest offset'),
  },
  { id: 'reset-page', act: openReset },
  { id: 'reset-preview', act: previewReset },
  {
    // It ran: the page waits for the consumers of the group.
    id: 'reset-done-stub',
    act: async (page) => {
      await stubCall(page, 'POST', /\/offsets:preview$/, 200, RESET_PREVIEW);
      await stubCall(page, 'POST', /\/offsets:reset$/, 200, {
        partitions: RESET_PREVIEW.partitions,
        moved: 2,
        movedTopics: ['orders'],
        notMovedTopics: [],
      });
      await previewReset(page);
      await holdConfirm(page, 'Reset 2 partitions');
    },
  },
  {
    id: 'reset-offset-needs-value',
    act: async (page) => {
      await resetTo(page, 'An offset');
      await exact(page, 'Offset').fill('ten');
      await page.waitForTimeout(600);
    },
  },
  {
    id: 'reset-offset-past-end',
    act: async (page) => {
      await resetTo(page, 'An offset');
      await exact(page, 'Offset').fill('99999999');
      await page.waitForTimeout(1600);
    },
    expectedStatus: [400],
  },
];

export const KAFKA_ROUTES: RouteSpec[] = [
  {
    // The capability ledger of a Kafka cluster with a feature this system cannot have: that row says "Not applicable"
    // and gives its reason, and is never worded as unavailable. The live answer plus that one row (-stub).
    area: 'kafka',
    id: 'capabilities',
    path: kafka('settings?tab=clusters-capabilities'),
    forbidden: true,
    scenes: [
      {
        id: 'not-applicable-stub',
        act: async (page) => {
          await page.route(
            (url) => url.pathname.startsWith('/api/') && /^\/api\/v1\/clusters\/[0-9a-f-]+$/.test(url.pathname),
            async (route) => {
              const body = await (await route.fetch()).json();
              body.capabilities.findings = [
                ...body.capabilities.findings,
                {
                  capability: 'routing',
                  status: 'UNAVAILABLE',
                  reason: 'Routing (diverts and bridges) does not exist on Kafka: a topic is a partitioned log.',
                  applicable: false,
                },
              ];
              await route.fulfill({ status: 200, contentType: 'application/json', json: body });
            },
          );
          await page.reload();
          await settle(page);
          const row = page.getByRole('button', { name: /^routing\s*Not applicable/ });
          await row.scrollIntoViewIfNeeded();
          await row.click();
          await page.waitForTimeout(400);
        },
      },
    ],
  },
  {
    area: 'kafka',
    id: 'groups',
    path: kafka('kafka/groups'),
    data: [GROUPS_EMPTY],
    filter: '?q=' + NO_MATCH,
    forbidden: true,
  },
  { area: 'kafka', id: 'groups-share-filter', path: kafka('kafka/groups?type=share') },
  { area: 'kafka', id: 'groups-empty-state-filter', path: kafka('kafka/groups?state=empty') },
  // An active group: members, a lag near zero. Its reset waits, naming the members.
  {
    area: 'kafka',
    id: 'group-active',
    path: kafka('kafka/groups/billing'),
    data: [{ path: kafka('kafka/groups/billing') }],
    forbidden: true,
    scenes: [{ id: 'reset-blocked-by-members', act: previewReset }],
  },
  // Empty and far behind: the group to reset.
  {
    area: 'kafka',
    id: 'group-lagging',
    path: kafka('kafka/groups/analytics'),
    data: [{ path: kafka('kafka/groups/analytics') }],
    scenes: RESET_SCENES,
  },
  {
    area: 'kafka',
    id: 'group-empty',
    path: kafka('kafka/groups/reporting'),
    data: [{ path: kafka('kafka/groups/reporting') }],
  },
  // A share group has no offsets to reset: the button is there, disabled, with the reason.
  {
    area: 'kafka',
    id: 'group-share',
    path: kafka('kafka/groups/fulfilment'),
    data: [{ path: kafka('kafka/groups/fulfilment') }],
  },
  { area: 'kafka', id: 'group-long-name', path: kafka(`kafka/groups/${encodeURIComponent(LONG_GROUP)}`) },
  { area: 'kafka', id: 'group-unknown', path: kafka('kafka/groups/zz-no-such-group'), expectedStatus: [404] },
  {
    area: 'kafka',
    id: 'topic-config',
    path: kafka('kafka/topics/orders/config'),
    data: [{ path: kafka('kafka/topics/orders/config'), empty: { internal: false, entries: [] } }],
    forbidden: true,
    scenes: [
      { id: 'change-dialog', act: (page) => clickShown(page, 'Change retention.ms') },
      {
        id: 'review',
        act: async (page) => {
          await clickShown(page, 'Change retention.ms');
          await dialogOf(page).getByRole('textbox', { name: 'New value' }).fill('86400000');
          await press(page, 'Keep this change');
          await press(page, 'Review changes');
          await dialogOf(page).waitFor();
        },
      },
      {
        id: 'review-rejected',
        act: async (page) => {
          await clickShown(page, 'Change retention.ms');
          await dialogOf(page).getByRole('textbox', { name: 'New value' }).fill('soon');
          await press(page, 'Keep this change');
          await press(page, 'Review changes');
          await dialogOf(page).waitFor();
          await page.waitForTimeout(800);
        },
        expectedStatus: [400],
      },
    ],
  },
  { area: 'kafka', id: 'topic-config-compacted', path: kafka('kafka/topics/customer-state/config') },
  // An internal topic: its configuration is read-only, with the reason, and every Change is disabled.
  { area: 'kafka', id: 'topic-config-internal', path: kafka('kafka/topics/__consumer_offsets/config') },
  {
    area: 'kafka',
    id: 'acls',
    path: kafka('kafka/acls'),
    data: [{ path: kafka('kafka/acls'), empty: EMPTY_PAGE }],
    filter: '?principal=' + NO_MATCH,
    forbidden: true,
    scenes: [
      { id: 'add-dialog', act: (page) => press(page, 'Add an ACL') },
      {
        id: 'add-invalid',
        act: async (page) => {
          await press(page, 'Add an ACL');
          await dialogOf(page).getByRole('textbox', { name: 'Principal' }).fill('app');
          await press(page, 'Add to the changes');
        },
      },
      {
        id: 'review-removal',
        act: async (page) => {
          await page
            .getByRole('button', { name: /^Remove Allow User:billing-service/ })
            .first()
            .click();
          await press(page, 'Review changes');
          await dialogOf(page).waitFor();
          await page.waitForTimeout(800);
        },
      },
    ],
  },
  {
    area: 'kafka',
    id: 'transactions',
    path: kafka('kafka/transactions'),
    data: [{ path: kafka('kafka/transactions'), empty: EMPTY_PAGE }],
    forbidden: true,
    scenes: [
      {
        id: 'abort-dialog',
        act: async (page) => {
          await page
            .getByRole('button', { name: /^Abort / })
            .first()
            .click();
          await dialogOf(page).waitFor();
          await page.waitForTimeout(1000);
        },
      },
      {
        // The search for transactions the coordinator does not know, with two found (the live stack needs OpenBroker 0.7.0).
        id: 'hanging-found-stub',
        act: async (page) => {
          await stubCall(page, 'POST', /hanging-transactions:find$/, 200, HANGING_FOUND);
          await press(page, 'Find hanging transactions');
          await page.waitForTimeout(1200);
        },
      },
      {
        id: 'hanging-none-stub',
        act: async (page) => {
          await stubCall(page, 'POST', /hanging-transactions:find$/, 200, EMPTY_PAGE);
          await press(page, 'Find hanging transactions');
          await page.waitForTimeout(1200);
        },
      },
      {
        id: 'hanging-abort-dialog-stub',
        act: async (page) => {
          await stubCall(page, 'POST', /hanging-transactions:find$/, 200, HANGING_FOUND);
          await stubCall(page, 'POST', /hanging-transactions:abort-preview$/, 200, {
            topic: 'orders',
            partition: 0,
            producerId: 4711,
            effect: 'Aborts the open transaction of producer 4711 on orders-0 and fences it: its next write fails.',
            recordsHeldBack: 842,
            etag: 'qa-etag',
          });
          await press(page, 'Find hanging transactions');
          await page.getByRole('button', { name: 'Abort on orders-0' }).click();
          await dialogOf(page).waitFor();
          await page.waitForTimeout(1000);
        },
      },
      {
        // A transaction that is still within its timeout: aborting it would fence a working producer, so the button is disabled with the system's reason.
        id: 'abort-not-hanging-stub',
        act: async (page) => {
          await stubCall(page, 'POST', /:abort-preview$/, 200, {
            id: 'payments-settlement',
            state: 'ongoing',
            released: [{ topic: 'payments', partition: 0 }],
            effect:
              'payments-settlement is open and within its timeout, so it is not hanging: aborting it would fence a producer that is working.',
            abortable: false,
            etag: 'qa-etag',
          });
          await page
            .getByRole('button', { name: /^Abort / })
            .first()
            .click();
          await dialogOf(page).waitFor();
          await page.waitForTimeout(1000);
        },
      },
    ],
  },
  // The shared screens on a Kafka cluster.
  {
    area: 'kafka-shared',
    id: 'subscriptions',
    path: kafka('subscriptions'),
    data: [{ path: kafka('subscriptions'), empty: { data: [], page: 1, pageSize: 50, count: 0, hasNext: false } }],
    filter: '?q=' + NO_MATCH,
    forbidden: true,
    scenes: [
      {
        id: 'backlog-reason',
        act: (page) =>
          page
            .getByRole('button', { name: /estimate/ })
            .first()
            .click(),
      },
      {
        id: 'backlog-drawer',
        act: async (page) => {
          await page
            .getByRole('button', { name: /estimate/ })
            .first()
            .click();
          await press(page, 'Show partitions');
          await dialogOf(page).first().waitFor();
          await page.waitForTimeout(1000);
        },
      },
      {
        // An active group among the rows: the preview refuses it, naming its members, and acts on the rest.
        id: 'bulk-purge-preview',
        act: async (page) => {
          await page.getByRole('checkbox', { name: 'Select all on this page' }).check();
          await press(page, 'Purge…');
          await dialogOf(page).waitFor();
          await page.waitForTimeout(1500);
        },
      },
    ],
  },
  {
    area: 'kafka-shared',
    id: 'destinations',
    path: kafka('destinations'),
    data: [{ path: kafka('destinations'), empty: { data: [], page: 1, pageSize: 50, count: 0, hasNext: false } }],
    scenes: [
      {
        id: 'truncate-dialog',
        act: async (page) => {
          await clickShown(page, 'Actions for orders');
          await page.getByRole('menuitem', { name: /Truncate/ }).click();
          await dialogOf(page).waitFor();
        },
      },
      {
        id: 'truncate-preview',
        act: async (page) => {
          await clickShown(page, 'Actions for orders');
          await page.getByRole('menuitem', { name: /Truncate/ }).click();
          await dialogOf(page)
            .getByRole('textbox', { name: /Delete records before/ })
            .fill('0:100');
          await press(page, 'Preview the cut');
          await page.waitForTimeout(1200);
        },
      },
      {
        id: 'truncate-held-stub',
        act: async (page) => {
          const answer = held(`Truncate topic "orders" on ${CLUSTERS.kafka}`);
          await stubCall(
            page,
            'POST',
            /:truncate$/,
            200,
            {
              records: 1250,
              groups: [
                { group: 'billing', records: 900 },
                { group: 'analytics', records: 350 },
              ],
            },
            {},
            isDryRun,
          );
          await stubCall(page, 'POST', /:truncate$/, answer.status, answer.json, answer.headers, isRun);
          await clickShown(page, 'Actions for orders');
          await page.getByRole('menuitem', { name: /Truncate/ }).click();
          await dialogOf(page)
            .getByRole('textbox', { name: /Delete records before/ })
            .fill('0:100');
          await press(page, 'Preview the cut');
          await page.waitForTimeout(1200);
          await holdConfirm(page, 'Truncate 1,250 records');
        },
      },
      {
        id: 'truncate-compacted-refused',
        act: async (page) => {
          await clickShown(page, 'Actions for customer-state');
          await page.getByRole('menuitem', { name: /Truncate/ }).click();
          await dialogOf(page)
            .getByRole('textbox', { name: /Delete records before/ })
            .fill('0:1');
          await press(page, 'Preview the cut');
          await page.waitForTimeout(1200);
        },
        expectedStatus: [409],
      },
    ],
  },
  {
    area: 'kafka-shared',
    id: 'messages-orders',
    path: kafka(`subscriptions/${subscription('billing', 'orders')}/messages`),
    data: [{ path: kafka('resources/kafka.group-topic/*/messages') }],
    forbidden: true,
    scenes: [
      {
        id: 'from-offset',
        act: async (page) => {
          await page.getByRole('combobox', { name: 'Start from' }).click();
          await page.getByRole('option', { name: 'An offset' }).click();
          await exact(page, 'Offset').fill('5');
          await press(page, 'Browse');
          await settle(page);
        },
      },
      {
        id: 'from-time',
        act: async (page) => {
          await page.getByRole('combobox', { name: 'Start from' }).click();
          await page.getByRole('option', { name: 'A time' }).click();
          await exact(page, 'Time (ISO-8601)').fill(new Date(Date.now() - 3_600_000).toISOString());
          await press(page, 'Browse');
          await settle(page);
        },
      },
      {
        id: 'offset-past-end',
        act: async (page) => {
          await page.getByRole('combobox', { name: 'Start from' }).click();
          await page.getByRole('option', { name: 'An offset' }).click();
          await exact(page, 'Offset').fill('99999999');
          await press(page, 'Browse');
          await settle(page);
        },
      },
      { id: 'selector-disabled-actions', act: (page) => pressAction(page) },
      {
        id: 'purge-refused-members',
        act: async (page) => {
          await pressAction(page, 'Purge subscription…');
          await dialogOf(page).waitFor();
          await page.waitForTimeout(1000);
        },
        expectedStatus: [409],
      },
      {
        // The estimate is taken, then the group began rebalancing: the run is refused and its reason stays in the dialog.
        id: 'purge-refused-rebalancing-stub',
        act: async (page) => {
          await stubCall(
            page,
            'POST',
            /:purge$/,
            200,
            { affectedCount: 0, skippedCount: 1200, cap: 100000, overCap: false, dryRun: true },
            {},
            isDryRun,
          );
          await stubCall(
            page,
            'POST',
            /:purge$/,
            409,
            {
              title: 'Failed precondition',
              status: 409,
              detail: 'The group began rebalancing. Try again when it is stable.',
            },
            {},
            isRun,
          );
          await pressAction(page, 'Purge subscription…');
          await dialogOf(page).waitFor();
          await page.waitForTimeout(1000);
          await holdConfirm(page, 'Skip 1,200 records');
        },
        expectedStatus: [409],
      },
      {
        id: 'purge-held-stub',
        act: async (page) => {
          const answer = held(`Purge subscription "billing" on ${CLUSTERS.kafka}`);
          await stubCall(
            page,
            'POST',
            /:purge$/,
            200,
            { affectedCount: 0, skippedCount: 1200, cap: 100000, overCap: false, dryRun: true },
            {},
            isDryRun,
          );
          await stubCall(page, 'POST', /:purge$/, answer.status, answer.json, answer.headers, isRun);
          await pressAction(page, 'Purge subscription…');
          await dialogOf(page).waitFor();
          await page.waitForTimeout(1000);
          await holdConfirm(page, 'Skip 1,200 records');
        },
      },
      {
        id: 'record-open',
        act: async (page) => {
          await page.getByRole('row').nth(1).click();
          await dialogOf(page).waitFor();
        },
      },
      {
        // The seed writes no headers, so the record's own answer is put in place with three: text, base64 and a masked one.
        id: 'record-open-with-headers-stub',
        act: async (page) => {
          await page.route(
            (url) => /\/messages\/\d+$/.test(url.pathname),
            async (route) => {
              if (route.request().method() !== 'GET') return route.fallback();
              const response = await route.fetch();
              const body = (await response.json()) as Record<string, unknown>;
              await route.fulfill({
                response,
                json: {
                  ...body,
                  headers: [
                    { name: 'tenant', value: 'eu-west', encoding: 'TEXT', masked: false },
                    { name: 'trace', value: 'AQIDBA==', encoding: 'BASE64', masked: false },
                    { name: 'authorization', value: '[masked]', encoding: 'TEXT', masked: true },
                  ],
                },
              });
            },
          );
          await page.getByRole('row').nth(1).click();
          await dialogOf(page).waitFor();
          await dialogOf(page).getByRole('group', { name: 'Record headers' }).waitFor();
        },
      },
      { id: 'produce-empty', act: openProduce },
      {
        id: 'produce-preview',
        act: async (page) => {
          await openProduce(page);
          await previewRecord(page);
        },
      },
      {
        // The topic changed between the preview and the write: the write is refused and the preview must be taken again.
        id: 'produce-stale-stub',
        act: async (page) => {
          await stubCall(page, 'POST', /\/messages\/produce$/, 412, {
            title: 'Precondition failed',
            status: 412,
            detail: 'The topic or its schema changed.',
          });
          await openProduce(page);
          await previewRecord(page);
          await holdConfirm(page, 'Produce 1 record to orders');
        },
        expectedStatus: [412],
      },
      {
        id: 'filter-scan',
        act: async (page) => {
          await exact(page, 'Filter (SQL WHERE)').fill('size > 0');
          await page.getByText('What the filter read').waitFor();
          await settle(page);
        },
      },
      {
        id: 'filter-empty',
        act: async (page) => {
          await exact(page, 'Filter (SQL WHERE)').fill(`key = '${NO_MATCH}'`);
          await page.getByText('No record in the scanned range matched').waitFor();
          await settle(page);
        },
      },
      {
        id: 'filter-invalid',
        act: async (page) => {
          await exact(page, 'Filter (SQL WHERE)').fill('size >');
          await page.getByText('The filter was not applied').waitFor();
          await settle(page);
        },
        expectedStatus: [400],
      },
      {
        id: 'follow-running',
        act: async (page) => {
          await page.getByRole('switch', { name: 'Follow' }).click();
          await page.getByText('Following live').waitFor();
          await settle(page);
        },
      },
      {
        id: 'follow-paused',
        act: async (page) => {
          await page.getByRole('switch', { name: 'Follow' }).click();
          await page.getByText('Following live').waitFor();
          await press(page, 'Pause');
          await page.getByText(/^Paused/).waitFor();
          await settle(page);
        },
      },
    ],
  },
  {
    // A bulk purge that ran: a run of Kafka subscriptions, one done, one failed because its group began
    // rebalancing, one refused at the preview because it has members. The run is the API's answer put in place.
    area: 'kafka-shared',
    id: 'bulk-run-stub',
    path: kafka('bulk/00000000-0000-4000-8000-00000000b001'),
    // The page asks for the run before the scene can stub it. Nothing has that run, so the first answer
    // is 404; the scene then installs the run and loads the page again.
    expectedStatus: [404],
    scenes: [
      {
        id: 'run-with-rebalancing-failure-stub',
        act: async (page) => {
          const cluster = /\/clusters\/([^/]+)/.exec(new URL(page.url()).pathname)?.[1] ?? '';
          const item = (
            ordinal: number,
            group: string,
            status: string,
            error: string | null,
            outcome: unknown[] | null,
          ) => ({
            ordinal,
            subscription: `kafka.group-topic/${group}/orders`,
            kind: 'kafka.group-topic',
            kindLabel: { singular: 'Group on topic', plural: 'Groups on topics' },
            status,
            error,
            warning: null,
            affected: status === 'REFUSED' ? null : 1200,
            nodes: [],
            outcome,
            startedAt: '2026-10-28T10:00:00Z',
            finishedAt: '2026-10-28T10:00:02Z',
          });
          const rebalancing = 'The group began rebalancing. Try again when it is stable.';
          await stubCall(page, 'GET', /\/bulk\/runs\/00000000-0000-4000-8000-00000000b001$/, 200, {
            run: {
              id: '00000000-0000-4000-8000-00000000b001',
              clusterId: cluster,
              operation: 'PURGE',
              status: 'PARTIAL',
              username: 'admin',
              createdAt: '2026-10-28T10:00:00Z',
              expiresAt: '2026-10-28T10:10:00Z',
              startedAt: '2026-10-28T10:00:00Z',
              finishedAt: '2026-10-28T10:00:03Z',
              total: 3,
              succeeded: 1,
              failed: 1,
              skipped: 1,
              estimate: 3600,
              estimateComplete: true,
              cap: 100000,
              overCap: false,
              overrideCap: false,
              continueOnFailure: false,
              disconnectConsumers: false,
              selection: {
                ids: [
                  'kafka.group-topic/analytics/orders',
                  'kafka.group-topic/reporting/orders',
                  'kafka.group-topic/billing/orders',
                ],
                q: null,
              },
              planHash: 'qa',
              auditEventId: null,
              error: null,
            },
            items: [
              item(0, 'analytics', 'SUCCEEDED', null, [
                { nodeId: 'cluster', nodeName: 'The whole cluster', status: 'APPLIED', affected: 1200 },
              ]),
              item(1, 'reporting', 'FAILED', rebalancing, [
                { nodeId: 'cluster', nodeName: 'The whole cluster', status: 'FAILED', error: rebalancing },
              ]),
              item(
                2,
                'billing',
                'REFUSED',
                'The group has 2 members (consumer-1, consumer-2). Stop them before purging.',
                null,
              ),
            ],
          });
          await page.goto(
            `${new URL(page.url()).origin}/clusters/${cluster}/bulk/00000000-0000-4000-8000-00000000b001`,
          );
          await page.waitForTimeout(800);
        },
      },
    ],
  },
  {
    area: 'kafka-shared',
    id: 'messages-tombstone',
    path: kafka(`subscriptions/${subscription('state-reader', 'customer-state')}/messages`),
  },
  {
    area: 'kafka-shared',
    id: 'messages-long-name',
    path: kafka(
      `subscriptions/${encodeURIComponent(`kafka.group-topic/${LONG_GROUP}/${LONG_GROUP.replaceAll('consumer-group', 'topic')}`)}/messages`,
    ),
  },
  // The schema registry: the subjects list, one subject, and the bindings. The stack's cluster carries a
  // registry (compose.qa-registry.yaml) and `kafka_seed_schemas` fills it. The empty, loading and error states
  // come from the API's own shape, as everywhere else.
  {
    area: 'schemas',
    id: 'subjects',
    path: kafka('kafka/schemas'),
    data: [{ path: kafka('kafka/schemas'), empty: EMPTY_PAGE }],
    filter: '?q=' + NO_MATCH,
    forbidden: true,
    scenes: [
      {
        id: 'registration-review',
        act: async (page) => {
          await press(page, 'Register a schema');
          const dialog = dialogOf(page);
          await dialog.getByRole('textbox', { name: 'Subject' }).fill('inventory-value');
          // The schema text sits behind a disclosure, closed by default.
          await dialog.getByRole('button', { name: 'Schema text' }).click();
          await dialog
            .getByRole('textbox', { name: 'Schema' })
            .fill('{"type":"record","name":"Inventory","fields":[{"name":"sku","type":"string"}]}');
          await press(page, 'Preview registration');
          await page.waitForTimeout(800);
        },
      },
    ],
  },
  {
    area: 'schemas',
    id: 'subject',
    path: kafka('kafka/schemas/orders-value'),
    data: [{ path: kafka('kafka/schemas/orders-value') }],
    forbidden: true,
    scenes: [
      {
        id: 'compatibility-review',
        act: async (page) => {
          await press(page, 'Set compatibility');
          await dialogOf(page).waitFor();
        },
      },
      {
        id: 'level-preview',
        act: async (page) => {
          await press(page, 'Set compatibility');
          await press(page, 'Preview compatibility');
          await page.waitForTimeout(800);
        },
      },
      {
        id: 'permanent-delete-review',
        act: async (page) => {
          await press(page, 'Permanently delete');
          await page.waitForTimeout(800);
        },
      },
      {
        // A soft delete: the subject stays listed as deleted, and the wording differs from a permanent one.
        id: 'soft-delete-review',
        act: async (page) => {
          await press(page, 'Delete subject');
          await page.waitForTimeout(800);
        },
      },
    ],
  },
  {
    area: 'schemas',
    id: 'bindings',
    path: kafka('kafka/schemas?tab=bindings'),
    data: [
      { path: kafka('kafka/schemas/bindings'), empty: { data: [], page: 1, pageSize: 0, count: 0, hasNext: false } },
    ],
  },
];

// ── Dead letters, copying records and re-driving them (46-kafka-dead-letters-transfer-bulk-tail) ─────────────────────

/** The one dead-letter topic of a stack with none, as the API answers once a broker declares one, and an operator maps one. */
// Six of the seven rules in RULES are on; together they list the three rule-matched rows of DEAD_LETTERS.
const NAMING = { topicNamesListed: true, topicNamesFailure: null, enabledRules: 6, excluded: 1 };

/** A row a naming rule matched, as the API answers it: by name until a sampled record's headers named an origin. */
const matchedRow = (name: string, over: Record<string, unknown> = {}) => ({
  id: `kafka.topic/${name}`,
  kind: 'kafka.topic',
  kindLabel: { singular: 'Topic', plural: 'Topics' },
  name,
  purpose: 'dead-letter',
  subscriptions: [],
  source: 'convention',
  evidence: 'name',
  rule: '{origin}.dlq',
  origins: [],
  nameOrigin: null,
  depth: 4,
  redrivenThrough: [],
  mappingId: null,
  ...over,
});

const DEAD_LETTERS = {
  settingsAvailable: true,
  naming: NAMING,
  destinations: [
    matchedRow('orders.dlq', { nameOrigin: 'kafka.topic/orders' }),
    matchedRow('payments-dlt', { evidence: 'headers', rule: '{origin}-dlt', origins: ['kafka.topic/payments'] }),
    matchedRow('lonely_dlq', { rule: '{origin}_dlq' }),
    {
      id: 'kafka.topic/orders.dlt',
      kind: 'kafka.topic',
      kindLabel: { singular: 'Topic', plural: 'Topics' },
      name: 'orders.dlt',
      purpose: 'dead-letter',
      subscriptions: [],
      source: 'broker',
      origins: ['kafka.topic/orders'],
      depth: 12,
      redrivenThrough: [{ partition: 0, offset: 3 }],
      mappingId: null,
    },
    {
      id: 'kafka.topic/payments.dlt',
      kind: 'kafka.topic',
      kindLabel: { singular: 'Topic', plural: 'Topics' },
      name: 'payments.dlt',
      purpose: 'dead-letter',
      subscriptions: [],
      source: 'operator',
      origins: ['kafka.topic/payments', 'kafka.topic/inventory'],
      depth: null,
      redrivenThrough: [],
      mappingId: '00000000-0000-0000-0000-0000000000d1',
    },
  ],
};

const page1 = (data: unknown[]) => ({ data, page: 1, pageSize: 500, count: data.length, hasNext: false });

const RULES = page1([
  { id: 'builtin:origin.dlq', pattern: '{origin}.dlq', builtin: true, enabled: true, convention: 'Common', matches: 1 },
  { id: 'builtin:origin-dlq', pattern: '{origin}-dlq', builtin: true, enabled: true, convention: 'Common', matches: 0 },
  { id: 'builtin:origin_dlq', pattern: '{origin}_dlq', builtin: true, enabled: true, convention: 'Common', matches: 1 },
  {
    id: 'builtin:origin.dlt',
    pattern: '{origin}.dlt',
    builtin: true,
    enabled: false,
    convention: 'Spring Kafka',
    matches: 0,
  },
  {
    id: 'builtin:origin-dlt',
    pattern: '{origin}-dlt',
    builtin: true,
    enabled: true,
    convention: 'Spring Kafka',
    matches: 1,
  },
  {
    id: 'builtin:error.origin.group',
    pattern: 'error.{origin}.{group}',
    builtin: true,
    enabled: true,
    convention: 'Spring Cloud Stream',
    matches: null,
  },
  {
    id: '00000000-0000-0000-0000-0000000000e1',
    pattern: '{origin}.failed',
    builtin: false,
    enabled: true,
    matches: 0,
    createdBy: 'sweep',
    createdAt: '2026-12-05T10:00:00Z',
  },
]);

const EXCLUSIONS = page1([
  {
    topic: 'kafka.topic/audit-failures',
    name: 'audit-failures',
    createdBy: 'sweep',
    createdAt: '2026-12-05T10:00:00Z',
  },
]);

const PREVIEW = {
  total: 22,
  matches: [
    { topic: 'kafka.topic/orders.failed', name: 'orders.failed', origin: 'kafka.topic/orders', listedAs: null },
    {
      topic: 'kafka.topic/payments.failed',
      name: 'payments.failed',
      origin: 'kafka.topic/payments',
      listedAs: 'convention',
    },
    { topic: 'kafka.topic/audit.failed', name: 'audit.failed', origin: null, listedAs: 'excluded' },
    // The server sends the first 20 matches by name and the total; these fill the page out to 20.
    ...Array.from({ length: 17 }, (_, i) => {
      const name = `service-${String(i + 1).padStart(2, '0')}`;
      return {
        topic: `kafka.topic/${name}.failed`,
        name: `${name}.failed`,
        origin: `kafka.topic/${name}`,
        listedAs: null,
      };
    }),
  ],
};

/** No rule matches anything: what an empty page's rules say, so the page and its rules tell the same story. */
const RULES_MATCHING_NOTHING = page1(
  (RULES.data as Record<string, unknown>[]).map((r) => ({ ...r, matches: r.matches === null ? null : 0 })),
);

/** Opens a closed section of the dead-letter page by its heading's button. */
async function openSection(page: Page, name: string) {
  const toggle = page.getByRole('heading', { level: 2, name }).getByRole('button');
  if ((await toggle.getAttribute('aria-expanded')) !== 'true') await toggle.click();
  await page.waitForTimeout(400);
}

/**
 * Answers the dead-letter view and what hangs off it (the rules and the exclusions), then opens the page again so it
 * is read. `view` is what the API answers for the topics; `excluded` the topics an operator hid.
 */
async function stubDeadLetters(
  page: Page,
  view: unknown = DEAD_LETTERS,
  { rules = RULES, excluded = EXCLUSIONS }: { rules?: unknown; excluded?: unknown } = {},
) {
  await page.route(
    (url) => url.pathname.startsWith('/api/') && /\/dead-letters\/rules$/.test(url.pathname),
    (route) => (route.request().method() === 'GET' ? route.fulfill({ json: rules }) : route.fallback()),
  );
  await page.route(
    (url) => url.pathname.startsWith('/api/') && /\/dead-letters\/exclusions$/.test(url.pathname),
    (route) => (route.request().method() === 'GET' ? route.fulfill({ json: excluded }) : route.fallback()),
  );
  await stubGet(page, /\/dead-letters$/, view);
}

/** Opens the dead-letter page at `source`, which the address keeps. */
async function showSource(page: Page, source: string) {
  const url = new URL(page.url());
  url.searchParams.set('source', source);
  await page.goto(url.toString());
  await settle(page);
}

/** Signs in as someone who may read messages and nothing more, so every manage control is shown disabled. */
async function asViewer(page: Page) {
  await page.route(
    (url) => url.pathname === '/api/v1/auth/me',
    async (route) => {
      if (route.request().method() !== 'GET') return route.fallback();
      const response = await route.fetch();
      const me = (await response.json()) as Record<string, unknown>;
      return route.fulfill({
        response,
        json: { ...me, grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['message:read'] }] },
      });
    },
  );
}

/** Types a pattern into the add-a-rule form and waits for its preview to be drawn. */
async function typeRule(page: Page, pattern: string) {
  await openSection(page, 'Naming rules');
  await page.getByRole('form', { name: 'Add a naming rule' }).getByLabel('Pattern').fill(pattern);
  await page.waitForTimeout(700);
}

const FINDINGS = {
  warn: {
    kind: 'WARN',
    code: 'redrive-overlap',
    words: 'Part of this span was re-driven before. Running it again sends those records a second time.',
  },
  refuse: { kind: 'REFUSE', code: 'target-missing', words: 'The topic orders-copy does not exist on this cluster.' },
  partitions: {
    kind: 'REFUSE',
    code: 'partition-count-differs',
    words:
      'The source has 3 partitions and payments has 6, so partitions cannot be kept. Copy without keeping them and each record goes to the partition its key hashes to.',
  },
};

/** A log run as the API answers one: a copy of orders to another topic of the same cluster. */
function logRunOf(over: Record<string, unknown> = {}) {
  return {
    id: '00000000-0000-0000-0000-0000000000a1',
    engine: 'LOG',
    purpose: 'COPY',
    state: 'PREVIEWED',
    source: {
      clusterId: '00000000-0000-0000-0000-0000000000c1',
      clusterName: CLUSTERS.kafka,
      topic: 'kafka.topic/orders',
    },
    target: {
      clusterId: '00000000-0000-0000-0000-0000000000c1',
      clusterName: CLUSTERS.kafka,
      topic: 'kafka.topic/orders-copy',
    },
    targets: [{ topic: 'kafka.topic/orders-copy', count: 1200, resolution: 'HEADER' }],
    unresolved: 0,
    estimate: 1200,
    estimateBytes: 480_000,
    partitionRule: 'KEEP',
    partitionRuleWords: 'Keeps partitions: both topics have 3.',
    spans: [0, 1, 2].map((partition) => ({ partition, from: 0, until: 400 })),
    planHash: 'sweep-plan',
    createdAt: new Date(Date.now() - 600_000).toISOString(),
    expiresAt: new Date(Date.now() + 1_200_000).toISOString(),
    findings: [],
    progress: [0, 1, 2].map((partition) => ({
      partition,
      next: 400,
      until: 400,
      copied: 400,
      missing: 0,
      inDoubtUntil: null,
      targetEndBefore: 0,
      targetEndAfter: 400,
    })),
    copied: 1200,
    missing: 0,
    inDoubt: 0,
    resumable: false,
    returnable: false,
    returnableReason: 'A copy on a log cannot be returned: the target keeps its records.',
    auditEventId: null,
    targetAuditEventId: null,
    lastError: null,
    stale: false,
    startedAt: new Date(Date.now() - 540_000).toISOString(),
    finishedAt: new Date(Date.now() - 60_000).toISOString(),
    username: 'admin',
    ...over,
  };
}

/** Answers the run's page with a log run, on the real page. */
const showRun = (page: Page, over: Record<string, unknown>) =>
  stubGet(page, /\/transfers\/runs\/[0-9a-f-]+$/, logRunOf(over));

/** Opens a dead-letter topic's Re-drive dialog and takes its preview, answered with `run`. */
async function redriveWith(page: Page, run: Record<string, unknown>) {
  // A re-drive stays on the cluster of the page: the stub's placeholder id would read as "another cluster".
  const cluster = /\/clusters\/([^/]+)/.exec(new URL(page.url()).pathname)?.[1];
  const here = (end: unknown) => ({ ...(end as Record<string, unknown>), ...(cluster ? { clusterId: cluster } : {}) });
  await stubGet(page, /\/dead-letters$/, DEAD_LETTERS);
  await stubCall(page, 'POST', /\/transfers\/preview$/, 201, {
    ...run,
    source: here(run.source),
    target: here(run.target),
  });
  await page.getByRole('button', { name: 'Re-drive orders.dlt' }).click();
  await dialogOf(page).waitFor();
  await press(page, 'Preview');
  await dialogOf(page)
    .getByText(/is unchanged; nothing is removed/)
    .waitFor();
  await page.waitForTimeout(300);
}

const REDRIVE = {
  purpose: 'REDRIVE',
  source: {
    clusterId: '00000000-0000-0000-0000-0000000000c1',
    clusterName: CLUSTERS.kafka,
    topic: 'kafka.topic/orders.dlt',
  },
  target: { clusterId: '00000000-0000-0000-0000-0000000000c1', clusterName: CLUSTERS.kafka, topic: null },
  targets: [{ topic: 'kafka.topic/orders', count: 9, resolution: 'HEADER' }],
  unresolved: 3,
  estimate: 9,
  estimateBytes: 3_600,
};

/** Opens the copy dialog of the topic's page and chooses a target, which the destinations list offers. */
async function chooseCopyTarget(page: Page) {
  await pressAction(page, 'Copy to topic…');
  const dialog = dialogOf(page);
  await dialog.waitFor();
  await dialog.getByLabel(/Target topic/).click();
  await page.getByRole('option', { name: 'payments', exact: true }).click();
}

const KAFKA_COPY_SCENES: Scene[] = [
  {
    id: 'copy-dialog',
    act: async (page) => {
      await pressAction(page, 'Copy to topic…');
      await dialogOf(page).waitFor();
    },
  },
  {
    id: 'copy-needs-a-topic',
    act: async (page) => {
      await pressAction(page, 'Copy to topic…');
      await dialogOf(page).waitFor();
      await press(page, 'Preview');
      await page.waitForTimeout(500);
      // The first invalid field takes focus and opens its list over its message; the heading takes the focus off it.
      await dialogOf(page).getByRole('heading').first().click();
      await page.waitForTimeout(200);
    },
  },
  {
    id: 'copy-preview-partitions-stub',
    act: async (page) => {
      await stubCall(
        page,
        'POST',
        /\/transfers\/preview$/,
        201,
        logRunOf({
          partitionRule: 'BY_KEY',
          partitionRuleWords: 'Each record goes to the partition its key hashes to.',
          findings: [FINDINGS.partitions],
        }),
      );
      await chooseCopyTarget(page);
      await press(page, 'Preview');
      await dialogOf(page)
        .getByText(/is unchanged; nothing is removed/)
        .waitFor();
      await page.waitForTimeout(300);
    },
  },
  {
    id: 'copy-preview-refused-stub',
    act: async (page) => {
      await stubCall(page, 'POST', /\/transfers\/preview$/, 201, logRunOf({ findings: [FINDINGS.refuse] }));
      await chooseCopyTarget(page);
      await press(page, 'Preview');
      await dialogOf(page).getByText(FINDINGS.refuse.words).waitFor();
      await page.waitForTimeout(300);
    },
  },
  {
    id: 'copy-held-stub',
    act: async (page) => {
      const response = held(`Copy 1,200 records from orders on ${CLUSTERS.kafka} to payments on ${CLUSTERS.kafka}`);
      await stubCall(page, 'POST', /\/transfers\/preview$/, 201, logRunOf());
      await stubCall(
        page,
        'POST',
        /\/transfers\/runs\/[0-9a-f-]+\/execute$/,
        response.status,
        response.json,
        response.headers,
      );
      await chooseCopyTarget(page);
      await press(page, 'Preview');
      await dialogOf(page)
        .getByText(/is unchanged; nothing is removed/)
        .waitFor();
      await holdConfirm(page, 'Copy 1,200 records');
    },
  },
];

export const KAFKA_COPY_ROUTES: RouteSpec[] = [
  {
    area: 'kafka-copy',
    id: 'dead-letters',
    path: kafka('dead-letters'),
    data: [
      { path: kafka('dead-letters'), empty: { destinations: [], settingsAvailable: true, naming: NAMING } },
      { path: kafka('dead-letters/rules'), empty: page1([]) },
      { path: kafka('dead-letters/exclusions'), empty: page1([]) },
    ],
    forbidden: true,
    scenes: [
      { id: 'topics-stub', act: (page) => stubDeadLetters(page) },
      {
        id: 'source-rule-stub',
        act: async (page) => {
          await stubDeadLetters(page);
          await showSource(page, 'rule');
        },
      },
      {
        id: 'source-filtered-empty-stub',
        act: async (page) => {
          await stubDeadLetters(page);
          await showSource(page, 'operator');
        },
      },
      {
        id: 'empty-stub',
        act: (page) =>
          stubDeadLetters(
            page,
            { destinations: [], settingsAvailable: true, naming: { ...NAMING, excluded: 0 } },
            { rules: RULES_MATCHING_NOTHING },
          ),
      },
      {
        id: 'unavailable-stub',
        act: (page) =>
          stubDeadLetters(page, {
            destinations: [],
            settingsAvailable: false,
            naming: { ...NAMING, topicNamesListed: false, excluded: 0 },
          }),
      },
      {
        id: 'names-not-listed-stub',
        act: (page) =>
          stubDeadLetters(
            page,
            {
              ...DEAD_LETTERS,
              destinations: DEAD_LETTERS.destinations.filter((d) => d.source !== 'convention'),
              naming: { ...NAMING, topicNamesListed: false, topicNamesFailure: 'the broker did not answer' },
            },
            { rules: page1((RULES.data as Record<string, unknown>[]).map((r) => ({ ...r, matches: null }))) },
          ),
      },
      {
        id: 'excluded-open-stub',
        act: async (page) => {
          await stubDeadLetters(page);
          await press(page, 'Excluded topics (1)');
          await page.getByRole('table', { name: 'Excluded topics' }).waitFor();
          await page.waitForTimeout(400);
        },
      },
      {
        id: 'excluded-error-stub',
        act: async (page) => {
          await stubDeadLetters(page);
          await stubCall(page, 'GET', /\/dead-letters\/exclusions$/, 500, { title: 'Server error', status: 500 });
          await press(page, 'Excluded topics (1)');
          await page.getByRole('button', { name: 'Retry' }).waitFor();
        },
      },
      {
        id: 'exclude-review-stub',
        act: async (page) => {
          await stubDeadLetters(page);
          await page.getByRole('button', { name: /^Actions for dead-letter topic lonely_dlq/ }).click();
          await page.getByRole('menuitem', { name: /^Exclude from dead letters/ }).click();
          await dialogOf(page).waitFor();
        },
      },
      {
        id: 'rules-stub',
        act: async (page) => {
          await stubDeadLetters(page);
          await openSection(page, 'Naming rules');
        },
      },
      {
        id: 'rule-switch-off-stub',
        act: async (page) => {
          await stubDeadLetters(page);
          await openSection(page, 'Naming rules');
          await page.getByRole('switch', { name: 'Use rule {origin}-dlt' }).click({ force: true });
          await dialogOf(page).waitFor();
        },
      },
      {
        id: 'add-open-stub',
        act: async (page) => {
          await stubDeadLetters(page);
          await openSection(page, 'Add a dead-letter topic');
        },
      },
      {
        id: 'rule-preview-stub',
        act: async (page) => {
          await stubDeadLetters(page);
          await stubGet(page, /\/dead-letters\/rules\/preview$/, PREVIEW);
          await typeRule(page, '{origin}.failed');
          await page.getByText('Matches 22 topics. The first 20, by name:').waitFor();
        },
      },
      {
        id: 'rule-preview-empty-stub',
        act: async (page) => {
          await stubDeadLetters(page);
          await stubGet(page, /\/dead-letters\/rules\/preview$/, { total: 0, matches: [] });
          await typeRule(page, '{origin}.nothing');
          await page.getByText('No topic on this cluster matches it yet.').waitFor();
        },
      },
      {
        id: 'rule-invalid-pattern',
        act: async (page) => {
          await openSection(page, 'Naming rules');
          await page.getByRole('form', { name: 'Add a naming rule' }).getByLabel('Pattern').fill('orders.failed');
          await page.keyboard.press('Tab');
          await page.waitForTimeout(300);
        },
      },
      {
        id: 'viewer-stub',
        act: async (page) => {
          await asViewer(page);
          await stubDeadLetters(page);
          await openSection(page, 'Add a dead-letter topic');
          await openSection(page, 'Naming rules');
        },
      },
      {
        id: 'map-form-invalid',
        act: async (page) => {
          await openSection(page, 'Add a dead-letter topic');
          await press(page, 'Add dead-letter topic');
          await page.waitForTimeout(500);
          // The invalid picker takes focus and opens its list, which can cover the form near the bottom of the window.
          await page.keyboard.press('Escape');
          await page.waitForTimeout(200);
        },
      },
      {
        id: 'map-form-own-origin',
        act: async (page) => {
          await openSection(page, 'Add a dead-letter topic');
          const form = page.getByRole('form', { name: 'Add a dead-letter topic' });
          await form.getByLabel(/Dead-letter topic/).click();
          await page.getByRole('option', { name: 'orders', exact: true }).click();
          await form.getByLabel(/Origin topics/).click();
          await page.getByRole('option', { name: 'orders', exact: true }).click();
          await press(page, 'Add dead-letter topic');
          await page.waitForTimeout(500);
          // The invalid picker takes focus and opens its list, which can cover the form near the bottom of the window.
          await page.keyboard.press('Escape');
          await page.waitForTimeout(200);
        },
      },
      {
        id: 'unmap-review-stub',
        act: async (page) => {
          await stubGet(page, /\/dead-letters$/, DEAD_LETTERS);
          await page.getByRole('button', { name: /^Actions for dead-letter topic payments\.dlt/ }).click();
          await page.getByRole('menuitem', { name: /^Remove mapping/ }).click();
          await dialogOf(page).waitFor();
        },
      },
      {
        id: 'redrive-preview-stub',
        act: (page) => redriveWith(page, logRunOf({ ...REDRIVE, findings: [FINDINGS.warn] })),
      },
      {
        id: 'redrive-name-stub',
        act: (page) =>
          redriveWith(
            page,
            logRunOf({
              ...REDRIVE,
              targets: [
                { topic: 'kafka.topic/orders', count: 9, resolution: 'HEADER' },
                { topic: 'kafka.topic/orders', count: 3, resolution: 'NAME' },
              ],
              unresolved: 0,
              estimate: 12,
              findings: [
                {
                  kind: 'WARN',
                  code: 'name-resolved-records',
                  words:
                    "3 records name no origin. They go to orders, read from this topic's name by the rule {origin}.dlt.",
                },
              ],
            }),
          ),
      },
      {
        id: 'redrive-nothing-resolves-stub',
        act: (page) =>
          redriveWith(
            page,
            logRunOf({
              ...REDRIVE,
              targets: [],
              unresolved: 12,
              estimate: 0,
              findings: [
                {
                  kind: 'REFUSE',
                  code: 'no-origin',
                  words:
                    'No record names a topic it came from, and no mapping does either, so nothing can be re-driven.',
                },
              ],
            }),
          ),
      },
      {
        id: 'redrive-overlap-stub',
        act: (page) =>
          redriveWith(
            page,
            logRunOf({
              ...REDRIVE,
              findings: [
                {
                  kind: 'WARN',
                  code: 'redrive-overlap',
                  words: 'Partition 0 was already re-driven up to offset 3. Records from there are sent again.',
                },
              ],
            }),
          ),
      },
    ],
  },
  {
    area: 'kafka-copy',
    id: 'messages-copy',
    path: kafka(`subscriptions/${subscription('billing', 'orders')}/messages`),
    data: [{ path: kafka('resources/kafka.group-topic/*/messages') }],
    scenes: KAFKA_COPY_SCENES,
  },
  {
    area: 'kafka-copy',
    id: 'transfer-run-log',
    path: kafka('transfers/00000000-0000-0000-0000-0000000000a1'),
    data: [{ path: kafka('transfers/runs/*') }],
    expectedStatus: [404],
    scenes: [
      {
        id: 'running-stub',
        act: (page) =>
          showRun(page, {
            state: 'RUNNING',
            finishedAt: null,
            copied: 700,
            progress: [
              {
                partition: 0,
                next: 400,
                until: 400,
                copied: 400,
                missing: 0,
                inDoubtUntil: null,
                targetEndBefore: 0,
                targetEndAfter: 400,
              },
              {
                partition: 1,
                next: 300,
                until: 400,
                copied: 300,
                missing: 0,
                inDoubtUntil: null,
                targetEndBefore: 0,
                targetEndAfter: null,
              },
              {
                partition: 2,
                next: 0,
                until: 400,
                copied: 0,
                missing: 0,
                inDoubtUntil: null,
                targetEndBefore: 0,
                targetEndAfter: null,
              },
            ],
          }),
      },
      { id: 'done-stub', act: (page) => showRun(page, { state: 'DONE' }) },
      {
        id: 'partial-stub',
        act: (page) =>
          showRun(page, {
            state: 'PARTIAL',
            missing: 40,
            copied: 1160,
            progress: [0, 1, 2].map((partition) => ({
              partition,
              next: 400,
              until: 400,
              copied: partition === 0 ? 360 : 400,
              missing: partition === 0 ? 40 : 0,
              inDoubtUntil: null,
              targetEndBefore: 0,
              targetEndAfter: 400,
            })),
          }),
      },
      {
        id: 'interrupted-in-doubt-stub',
        act: (page) =>
          showRun(page, {
            state: 'INTERRUPTED',
            resumable: true,
            inDoubt: 500,
            copied: 700,
            finishedAt: null,
            lastError: 'The target broker stopped answering.',
            progress: [
              {
                partition: 0,
                next: 400,
                until: 400,
                copied: 400,
                missing: 0,
                inDoubtUntil: null,
                targetEndBefore: 0,
                targetEndAfter: 400,
              },
              {
                partition: 1,
                next: 300,
                until: 400,
                copied: 300,
                missing: 0,
                inDoubtUntil: 400,
                targetEndBefore: 0,
                targetEndAfter: null,
              },
              {
                partition: 2,
                next: 0,
                until: 400,
                copied: 0,
                missing: 0,
                inDoubtUntil: null,
                targetEndBefore: 0,
                targetEndAfter: null,
              },
            ],
          }),
      },
      {
        id: 'stop-review-stub',
        act: async (page) => {
          await showRun(page, { state: 'RUNNING', finishedAt: null, copied: 700 });
          await press(page, 'Stop');
          await dialogOf(page).waitFor();
        },
      },
      {
        id: 'return-unavailable-stub',
        act: async (page) => {
          await showRun(page, { state: 'DONE' });
          await page.getByRole('button', { name: 'Why returning this copy is unavailable' }).click();
          await page.waitForTimeout(500);
        },
      },
    ],
  },
];
