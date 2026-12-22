/**
 * The screens and states of the review-findings change (138): the Create destination dialog on Artemis and ActiveMQ
 * Classic, the destination picker, Kafka's permission states, the mode group of Supported features, the Classic
 * message-store field and the network topology.
 *
 * Routes that name `:network` need the Classic network `just qa-up` makes with `scripts/qa-seed-activemq-network.sh`
 * (cluster "activemq-network", broker-a and broker-b joined by a duplex network connector). A Kafka account without
 * the ACLs, a ZooKeeper-mode cluster and a stack with no destination cannot be put in by the seed in one stack, so
 * those states are the real page answered with what the server answers there (`-stub` or a route's `stub`).
 *
 * Nothing here confirms a mutation: the Create dialogs stop at their preview, which asks the broker for a dry run.
 */
import type { Page } from '@playwright/test';

import type { components } from '../../src/kernel/api/schema.d.ts';
import { NO_MATCH, dialogOf, exact, press, settle, stubCall, stubGet } from './kafka.ts';
import type { RouteSpec, Scene } from './routes.ts';

type PartitionRow = components['schemas']['PartitionRow'];
type FeatureEntry = components['schemas']['FeatureEntryView'];

const cluster = (rest: string) => `/clusters/:cluster/${rest}`;
const kafka = (rest: string) => `/clusters/:kafka/${rest}`;
const network = (rest: string) => `/clusters/:network/${rest}`;

/* ------------------------------------------------------------------ Create destination */

/** The name the preview is asked about: a dry run, so nothing is created. */
const PREVIEW_NAME = 'qa.sweep.create-preview';

/** A field of the open dialog, by its label. */
const inDialog = (page: Page, label: string) => dialogOf(page).getByLabel(label, { exact: true });

/** Presses the button that opens the Create dialog and waits for its Name field. */
async function openCreate(page: Page, button: string) {
  await press(page, button);
  await inDialog(page, 'Name').waitFor();
}

/** The Create dialog's steps: the form, the form refused, and the review the broker's dry run fills. */
const createScenes = (button: string): Scene[] => [
  { id: 'create-form', act: (page) => openCreate(page, button) },
  {
    id: 'create-invalid',
    act: async (page) => {
      await openCreate(page, button);
      await dialogOf(page)
        .getByRole('button', { name: /^Preview the / })
        .click();
      await settle(page);
    },
  },
  {
    id: 'create-review',
    act: async (page) => {
      await openCreate(page, button);
      await inDialog(page, 'Name').fill(PREVIEW_NAME);
      await dialogOf(page)
        .getByRole('button', { name: /^Preview the / })
        .click();
      await dialogOf(page).getByText('Nothing has been created yet.').waitFor();
      await settle(page);
    },
  },
];

/* ------------------------------------------------------------------ the destination picker */

/** Opens New subscription and puts the pointer in its Destination field, the picker with the cluster's destinations. */
async function openPicker(page: Page) {
  await press(page, 'New subscription');
  await inDialog(page, 'Destination').click();
  await settle(page);
}

const NONE = { data: [], page: 1, pageSize: 50, count: 0, hasNext: false };
const SUBSCRIPTIONS = /^\/api\/v1\/clusters\/[^/]+\/subscriptions$/;

const PICKER_SCENES: Scene[] = [
  {
    id: 'picker-list',
    act: async (page) => {
      await openPicker(page);
      await page.getByRole('option').first().waitFor();
    },
  },
  {
    id: 'picker-filtered-empty',
    act: async (page) => {
      await openPicker(page);
      await inDialog(page, 'Destination').fill(NO_MATCH);
      await dialogOf(page).getByText('No destination on this cluster matches that name.', { exact: false }).waitFor();
    },
  },
  {
    // A cluster with no subscription answers the picker with nothing: the reason is said, and the name can still be typed.
    id: 'picker-empty-stub',
    act: async (page) => {
      await stubGet(page, SUBSCRIPTIONS, NONE);
      await openPicker(page);
      await inDialog(page, 'Destination').fill('orders');
      await dialogOf(page).getByText('No destination on this cluster matches that name.', { exact: false }).waitFor();
    },
  },
];

/* ------------------------------------------------------------------ Kafka permission states */

/** What the server answers when Kafka refuses the account a read: the ACL it lacks is in the detail. */
const ACL_REFUSED = {
  type: 'https://rahdar.dev/problems/kafka-acl-refused',
  title: 'Kafka refused this account',
  status: 403,
  detail:
    'The account signed in, but no Kafka ACL lets it read access control lists: that needs the Describe operation on the Cluster resource.',
};

const refuse = (path: RegExp) => (page: Page) => stubCall(page, 'GET', path, 403, ACL_REFUSED);

/** A partition whose log directories the account may not describe: sizes and lags stay empty, never zero. */
const unreadable = (partition: number, over: Partial<PartitionRow> = {}): PartitionRow => ({
  topic: 'orders',
  partition,
  leader: 1,
  replicas: [1, 2],
  inSyncReplicas: [1, 2],
  offlineReplicas: [],
  logStartOffset: 0,
  logEndOffset: 1000,
  sizeBytes: null,
  replicasOnBroker: [
    { broker: 1, bytes: null, offsetLag: null, future: false },
    { broker: 2, bytes: null, offsetLag: null, future: false },
  ],
  preferredLeader: true,
  localLogStartOffset: null,
  tieredOffset: null,
  tieredOffsetReason: null,
  logDirsUnavailable: 'refused: Kafka does not let this account describe log directories (Describe on the cluster)',
  ...over,
});

const serveRows = (path: RegExp, data: PartitionRow[]) => (page: Page) =>
  stubCall(page, 'GET', path, 200, { data, pageSize: 100, hasNext: false, next: null });

const ACLS = /^\/api\/v1\/clusters\/[^/]+\/kafka\/acls$/;
const REPLICATION = /^\/api\/v1\/clusters\/[^/]+\/kafka\/replication$/;
const PARTITIONS = /^\/api\/v1\/clusters\/[^/]+\/kafka\/topics\/[^/]+\/partitions$/;

/** The features only a KRaft cluster has, as the ledger lists them on a ZooKeeper cluster. */
const KRAFT_ONLY: FeatureEntry[] = [
  ['kafka.quorum', 'Controller quorum', 'Only on KRaft clusters: ZooKeeper has no controller quorum.'],
  ['kafka.fenced-brokers', 'Fenced brokers', 'Only on KRaft clusters: brokers are not fenced in ZooKeeper mode.'],
].map(([id, label, reason]) => ({
  id,
  label,
  group: 'observe',
  access: 'READ',
  state: 'NOT_APPLICABLE',
  reason,
  remedy: { kind: 'CONFIGURATION', text: '', snippet: null, mediaType: null, cause: 'mode' },
  nodes: [],
}));

/** The cluster as the server reads one in ZooKeeper mode: its ledger says the mode and the features that need KRaft. */
async function inZooKeeperMode(page: Page) {
  await page.route(
    (url) => /^\/api\/v1\/clusters\/[^/]+$/.test(url.pathname),
    async (route) => {
      if (route.request().method() !== 'GET') return route.fallback();
      const response = await route.fetch();
      const body = (await response.json()) as { features?: { entries: FeatureEntry[] } };
      const features = body.features;
      if (!features) return route.fulfill({ response, json: body });
      const ids = new Set(KRAFT_ONLY.map((entry) => entry.id));
      return route.fulfill({
        response,
        json: {
          ...body,
          features: {
            ...features,
            mode: 'ZooKeeper',
            entries: [...features.entries.filter((entry) => !ids.has(entry.id)), ...KRAFT_ONLY],
          },
        },
      });
    },
  );
}

/* ------------------------------------------------------------------ the Classic message-store field */

/** Opens the second node's message store, the field a network sets per broker. */
async function openStore(page: Page) {
  await exact(page, 'Node 2 message store').click();
  await page.getByRole('option').first().waitFor();
}

const STORE_SCENES: Scene[] = [
  { id: 'store-options', act: openStore },
  {
    // The choice moves the topology words under the nodes from a network to a shared-store pair; it is not saved.
    id: 'store-shared',
    act: async (page) => {
      await openStore(page);
      await page.getByRole('option', { name: /^Shared with / }).click();
      await settle(page);
    },
  },
];

export const REVIEW_FINDINGS_ROUTES: RouteSpec[] = [
  // Create destination, on Artemis ("New destination") and on a Classic network ("New topic")
  {
    area: 'resources',
    id: 'destinations-create-artemis',
    path: cluster('destinations'),
    forbidden: true,
    scenes: createScenes('New destination'),
  },
  {
    area: 'resources',
    id: 'destinations-create-classic',
    path: network('destinations'),
    forbidden: true,
    scenes: createScenes('New topic'),
  },

  // The destination picker: its list, a name nothing matches, and a cluster with none
  { area: 'resources', id: 'subscriptions-picker', path: cluster('subscriptions'), scenes: PICKER_SCENES },

  // Kafka answers an account without the ACLs: a permission state naming the ACL, not an error card
  {
    area: 'kafka-permission',
    id: 'acls-refused',
    path: kafka('kafka/acls'),
    stub: refuse(ACLS),
    expectedStatus: [403],
  },
  {
    area: 'kafka-permission',
    id: 'replication-refused',
    path: kafka('kafka/replication'),
    stub: refuse(REPLICATION),
    expectedStatus: [403],
  },
  {
    area: 'kafka-permission',
    id: 'replication-log-dirs-refused',
    path: kafka('kafka/replication'),
    stub: serveRows(REPLICATION, [unreadable(0, { inSyncReplicas: [1] }), unreadable(2, { inSyncReplicas: [2] })]),
  },
  {
    area: 'kafka-permission',
    id: 'partitions-refused',
    path: kafka('kafka/topics/orders'),
    stub: refuse(PARTITIONS),
    expectedStatus: [403],
  },
  {
    area: 'kafka-permission',
    id: 'partitions-log-dirs-refused',
    path: kafka('kafka/topics/orders'),
    stub: serveRows(PARTITIONS, [unreadable(0), unreadable(1), unreadable(2)]),
  },

  // Supported features: the features a ZooKeeper cluster lacks, in a group of their own under the mode
  {
    area: 'settings',
    id: 'cluster-settings-supported-features-zookeeper-mode',
    path: kafka('settings?tab=supported-features'),
    stub: inZooKeeperMode,
  },

  // The Classic network's connection: each broker's message store
  {
    area: 'settings',
    id: 'cluster-settings-connection-classic-network',
    path: network('settings?tab=clusters-connection'),
    forbidden: true,
    scenes: STORE_SCENES,
  },
];
