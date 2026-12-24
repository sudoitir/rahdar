/**
 * Every route the screenshot sweep visits, and what each one's data looks like when it is empty.
 *
 * A route lists the API calls that fill it (`data`). The sweep makes the loading, error and empty
 * states by answering exactly those calls: never answering, a 503 problem document, or `empty`.
 * `empty` is the endpoint's own empty shape, never an empty body: a view that gets `{}` where it
 * expects `{ data: [] }` crashes, and a crash is not an empty state.
 *
 * Paths are relative to `/api/v1`. `:cluster` is the seeded cluster's id; `*` is one path segment.
 * The shell's own calls (who is signed in, the manifest, the event stream) are never answered by the
 * sweep: a route that names one is refused when the sweep starts.
 *
 * `scripts/qa-seed.sh` creates what the cluster routes need.
 */
import type { Page } from '@playwright/test';

import {
  BELL_SCENES,
  CONNECTION_SCENES,
  HELD_QUEUE,
  HELD_TOAST_SCENES,
  REGISTER_AGAIN_SCENES,
  REGISTER_SCENES,
  SETTINGS_DRAFT_SCENES,
  TEAMS_SCENES,
} from './scenes.ts';
import { DASHBOARD_DATA, DASHBOARD_SCENES } from './dashboard.ts';
import { ESTATE_UNREACHABLE_SCENES, KAFKA_COPY_ROUTES, KAFKA_ROUTES, REGISTRATION_ROUTES } from './kafka.ts';
import { REVIEW_FINDINGS_ROUTES } from './reviewFindings.ts';
import { KAFKA_CHANGE_ROUTES } from './kafkaChange.ts';
import { RABBITMQ_ROUTES, REGISTER_RABBITMQ_ROUTES } from './rabbitmq.ts';
import { ACTIVEMQ_ROUTES } from './registration.ts';
import { OVERVIEW_FIXTURE_ROUTES, OVERVIEW_ROUTES } from './overview.ts';
import { TOPOLOGY_FIXTURE_ROUTES, TOPOLOGY_ROUTES } from './topology.ts';
import { designSystemRoutes } from './designSystem.ts';
import { SHELL_ROUTES } from './shell.ts';

export interface DataCall {
  path: string;
  /** What the call answers when the thing it lists is empty; absent where there is no empty shape. */
  empty?: unknown;
}

/**
 * A state reached by acting on the page once it has settled: a connection check run, a dialog opened, a
 * field changed. It is captured in every width and scheme, signed in as the route's account, with every check
 * of a plain capture; layout shift counts from navigation, so an action that moves the page is a finding.
 */
export interface Scene {
  /** The capture's file name and its `--states` value: lower-case words joined by hyphens. */
  id: string;
  act: (page: Page) => Promise<void>;
  /** The action leaves a request hanging on purpose, to capture a loading state, so the page is not expected to go idle. */
  loading?: boolean;
  /** The action sends a request nothing answers, to capture a busy control: its failure to arrive is not a finding. */
  unanswered?: boolean;
  /** Statuses the action provokes on purpose, such as a check that a broker refuses. */
  expectedStatus?: number[];
  /**
   * Why the action moves the page on purpose (a banner that arrives with the state it provokes). The layout-shift budget
   * then holds the page to its first paint, up to the action; what the action moves is still recorded.
   */
  changesLayout?: string;
  /** Who acts, when not the route's account. */
  auth?: 'admin' | 'requester';
}

export interface RouteSpec {
  /** The feature or screen the route belongs to, for `--only`. */
  area: string;
  /** The directory the captures go in. */
  id: string;
  /** The address, with `:cluster` for the seeded cluster's id. */
  path: string;
  /**
   * Who is signed in: the administrator unless named. `none` for the login screen, which is only shown to a
   * signed-out browser; `requester` for the held-request screens, as `sweep/approval-provider/install.sh` sets up;
   * `one` for the user `scripts/qa-seed.sh` granted one cluster of the three.
   */
  auth?: 'admin' | 'reader' | 'requester' | 'one' | 'none';
  /**
   * The route shows a spinner, a skeleton or a busy control on purpose (a design-system state that demonstrates
   * loading): it is captured as a loading state is, without waiting for the page to stop being busy.
   */
  busy?: boolean;
  /** The calls that fill the route. Without any, the loading, error and empty states are skipped. */
  data?: DataCall[];
  /** A query string that matches nothing the seed made, for the filtered-empty state. */
  filter?: string;
  /** Also capture it as the read-only account, for the permission-denied state. */
  forbidden?: boolean;
  /** In the forbidden state only a 403 is the denial: a 404 there is a screen that hides that the page exists, and a finding. */
  strictForbidden?: boolean;
  /**
   * Statuses the route answers on purpose: a signed-out page probes the session and is refused, a
   * stale link asks for a run nothing has. The browser logs them, and they are not findings.
   */
  expectedStatus?: number[];
  /**
   * Console errors the route provokes on purpose, by a part of their text: the error boundary's log of a failure the
   * route injected. They are not findings; any other console error still is.
   */
  expectedConsoleErrors?: string[];
  /**
   * Waits for what the route draws once its data has arrived (a diagram, a grid), before a default capture or a scene,
   * for a view whose content is drawn after the shell stops reporting that it is busy.
   */
  ready?: (page: Page) => Promise<void>;
  /** The states reached by acting on the page. */
  scenes?: Scene[];
  /**
   * Answers requests with a fixture instead of the stack, before the page is opened: for a state the stack cannot be put in
   * (a hundred nodes, a split brain, a refusal). It is registered first, so the loading, error and empty states still
   * take their requests over it.
   */
  stub?: (page: Page) => Promise<void>;
}

/** Every list answers in this envelope (ADR-0149). */
const page = { data: [], page: 1, pageSize: 50, count: 0, hasNext: false };
const paged = (path: string): DataCall => ({ path, empty: page });

/** The 200-character address qa-seed.sh creates a queue on. */
export const LONG_ADDRESS = `qa.long-address.${Array.from({ length: 16 }, (_, i) => `segment-${String(i + 1).padStart(2, '0')}.`).join('')}terminal`;

/** The overview of an estate with no cluster: every list empty, every total zero and exact. */
const EMPTY_OVERVIEW = {
  asOf: '2026-01-01T00:00:00Z',
  partial: false,
  partialReasons: [],
  totals: {
    clusters: 0,
    health: { ok: 0, degraded: 0, critical: 0, unknown: 0, unreachable: 0 },
    nodes: { total: 0, reachable: 0, accuracy: 'EXACT', reason: null },
    backlog: { value: 0, accuracy: 'EXACT', reason: null },
    inFlight: { value: 0, accuracy: 'EXACT', reason: null },
    consumers: { value: 0, accuracy: 'EXACT', reason: null },
    deadLetters: { value: 0, accuracy: 'EXACT', reason: null },
    firingAlerts: { state: 'OK', count: 0, clusters: 0, reason: null },
  },
  systems: [],
  clustersTruncated: 0,
  environments: [],
  attention: { items: [], truncated: 0 },
  topBacklogs: { items: [], truncated: 0 },
  stalled: { items: [], truncated: 0 },
  recentChanges: { state: 'OK', reason: null, items: [] },
  alertingEnabled: true,
  consumerHealthEnabled: true,
  troubled: { items: [], truncated: 0 },
};

const NO_MATCH = 'zz-nothing-matches-this';
const cluster = (rest: string) => `/clusters/:cluster/${rest}`;
const stateless = (area: string, id: string, path: string, extra: Partial<RouteSpec> = {}): RouteSpec => ({
  area,
  id,
  path,
  ...extra,
});

/** A cluster's resource listing: one paged call, filtered by `q`. `api` is the endpoint when it is not the screen's own word. */
const listing = (area: string, id: string, resource: string, api: string = resource): RouteSpec => ({
  area,
  id,
  path: cluster(resource),
  data: [paged(cluster(api))],
  filter: `?q=${NO_MATCH}`,
  forbidden: true,
});

const ADMIN_TABS: { tab: string; data: DataCall[] }[] = [
  { tab: 'users', data: [paged('/users'), paged('/roles')] },
  { tab: 'roles', data: [paged('/roles'), paged('/permissions')] },
  { tab: 'api-keys', data: [paged('/admin/tokens')] },
  {
    tab: 'approvals',
    data: [{ path: '/approval-policies', empty: { data: [], pageSize: 50, hasNext: false, next: null } }],
  },
  {
    tab: 'legal-holds',
    data: [
      {
        path: '/legal-holds',
        empty: {
          data: [],
          pageSize: 100,
          hasNext: false,
          next: null,
          active: 0,
          maxActive: 200,
          instancesWithoutHolds: 0,
        },
      },
    ],
  },
  {
    tab: 'integrity',
    data: [
      { path: '/audit-chain' },
      { path: '/audit-chain/verifications', empty: { data: [], pageSize: 100, hasNext: false, next: null } },
    ],
  },
  { tab: 'destinations', data: [paged('/audit-destinations')] },
  { tab: 'environments', data: [paged('/environments')] },
  { tab: 'group-mappings', data: [paged('/identity/providers/*/group-mappings')] },
  { tab: 'data', data: [{ path: '/data/stores', empty: { stores: [] } }, { path: '/data/health' }] },
  { tab: 'governance-rules', data: [paged('/governance/rules')] },
  { tab: 'governance-findings', data: [paged('/governance/findings')] },
  { tab: 'plugins', data: [{ path: '/admin/plugins' }] },
  { tab: 'encryption-keys', data: [{ path: '/settings' }] },
  { tab: 'diagnostics', data: [{ path: '/diagnostics/summary' }] },
  { tab: 'rahdar-health', data: [{ path: '/settings' }] },
  { tab: 'updates', data: [{ path: '/settings' }] },
];

/** A cluster's Settings sections (`settings.sections` contributions): only what is about that cluster. */
const CLUSTER_SETTINGS_TABS = ['clusters-connection', 'supported-features', 'sql-index', 'clusters-remove'];

/** The estate's Settings tabs: its sections (`estate.settings.sections`) and one per settings category. */
const SETTINGS_TABS = [
  'alerting-channels',
  ...['alerting', 'apitokens', 'approvals', 'brokerconfig', 'broker', 'events', 'governance', 'lifecycle'],
  ...['stream', 'flow', 'inbox', 'mcp', 'transfer', 'identity-local', 'rr', 'scrape', 'security', 'setupreview'],
  'settings',
];

/** One held request's page in each state the requester's requests reached, as `approval-provider/install.sh` leaves them. */
const HELD_STATES = ['HELD', 'SUCCEEDED', 'REJECTED', 'CANCELLED', 'EXPIRED', 'REFUSED'];
const heldList = (path: string): DataCall => ({ path, empty: { items: [], next: null } });

export const ROUTES: RouteSpec[] = [
  // The design system's own page, one capture per shared part and state; it makes no API call (ADR-0249).
  ...designSystemRoutes(),
  // The shell's header, sidebar, freshness, palette, missing pages and signed-out screens (ADR-0270)
  ...SHELL_ROUTES,
  // The shell
  {
    area: 'shell',
    id: 'home',
    path: '/',
    data: DASHBOARD_DATA(EMPTY_OVERVIEW),
    scenes: [...ESTATE_UNREACHABLE_SCENES, ...DASHBOARD_SCENES],
  },
  // The Dashboard as a user granted one cluster of the three: only that cluster, its totals and its attention.
  {
    area: 'shell',
    id: 'home-one-cluster',
    path: '/',
    auth: 'one',
    data: DASHBOARD_DATA(EMPTY_OVERVIEW),
  },
  // The estate's own pages (ADR-0235).
  {
    area: 'estate',
    id: 'subscriptions',
    path: '/subscriptions',
    data: [paged('/clusters'), paged('/subscriptions')],
    filter: `?q=${NO_MATCH}`,
    forbidden: true,
  },
  { area: 'estate', id: 'clusters', path: '/clusters', data: [paged('/clusters')], forbidden: true },
  {
    area: 'estate',
    id: 'alerts',
    path: '/alerts',
    data: [paged('/alerts/firing')],
    // A seeded cluster the sweep's admin may read, narrowed to: unknown ids are refused as not found (alerting spec).
    filter: '?cluster=:rabbit',
    forbidden: true,
  },
  { area: 'estate', id: 'admin', path: '/admin', forbidden: true },
  stateless('shell', 'login', '/login', { auth: 'none', expectedStatus: [401] }),
  {
    area: 'shell',
    id: 'account',
    path: '/account',
    data: [paged('/auth/sessions'), paged('/tokens'), { path: '/auth/mfa' }],
  },
  stateless('identity-local', 'change-password', '/change-password'),
  stateless('identity-local', 'enrol-second-factor', '/enrol-second-factor'),
  stateless('plugins', 'plugin-unavailable-root', '/p/qa-missing/anything'),
  stateless('plugins', 'plugin-unavailable-cluster', cluster('p/qa-missing/anything')),
  ...ADMIN_TABS.map(({ tab, data }): RouteSpec => ({
    area: 'admin',
    id: `admin-${tab}`,
    path: `/admin?tab=${tab}`,
    data,
    forbidden: true,
  })),
  {
    area: 'admin',
    id: 'admin-teams',
    path: '/admin?tab=teams',
    data: [paged('/teams')],
    filter: `&teamQ=${NO_MATCH}`,
    forbidden: true,
    scenes: TEAMS_SCENES,
  },

  // Registering a cluster, from its own page. `register` needs a stack whose Artemis brokers are not registered,
  // so that the check can succeed: `just qa-up`'s seed registers them, so remove that cluster first. The Kafka
  // outcomes (kafka.ts) do not: a cluster already registered is one of them.
  { area: 'onboarding', id: 'register', path: '/clusters/new?system=artemis', scenes: REGISTER_SCENES },
  ...REGISTRATION_ROUTES,
  ...REGISTER_RABBITMQ_ROUTES,
  ...ACTIVEMQ_ROUTES,
  {
    area: 'onboarding',
    id: 'register-again',
    path: '/clusters/new?system=artemis',
    scenes: REGISTER_AGAIN_SCENES,
  },

  // A Kafka cluster's own screens, and the shared ones on it (kafka.ts)
  ...KAFKA_ROUTES,
  ...KAFKA_COPY_ROUTES,
  ...KAFKA_CHANGE_ROUTES,

  // The review-findings screens: Create destination, the picker, Kafka permission states, modes, Classic stores
  ...REVIEW_FINDINGS_ROUTES,

  // A RabbitMQ cluster's own screens, and the shared ones on it (rabbitmq.ts)
  ...RABBITMQ_ROUTES,

  // Cluster views
  // The topology of every system's seeded cluster (topology.ts)
  ...TOPOLOGY_ROUTES,
  ...TOPOLOGY_FIXTURE_ROUTES,
  // The cluster Overview (overview.ts)
  ...OVERVIEW_ROUTES,
  ...OVERVIEW_FIXTURE_ROUTES,
  listing('subscriptions', 'subscriptions', 'subscriptions'),
  listing('triage', 'consumer-health', 'consumer-health'),
  {
    area: 'messages',
    id: 'messages-dlq-queue',
    path: cluster('subscriptions/DLQ/messages'),
    data: [
      {
        path: cluster('resources/artemis.queue/*/messages'),
        empty: { ...page, node: 'primary', transport: 'jolokia' },
      },
    ],
  },
  {
    area: 'messages',
    id: 'messages-long-name',
    path: cluster(`subscriptions/${LONG_ADDRESS}/messages`),
    data: [
      {
        path: cluster('resources/artemis.queue/*/messages'),
        empty: { ...page, node: 'primary', transport: 'jolokia' },
      },
    ],
  },
  {
    area: 'messages',
    id: 'dead-letters',
    path: cluster('dead-letters'),
    data: [{ path: cluster('dead-letters'), empty: { destinations: [], settingsAvailable: true } }],
  },
  {
    area: 'metrics',
    id: 'metrics',
    path: cluster('metrics'),
    // React's development build warns when TanStack Router's lazy route component suspends on its chunk and renders
    // without use() once the chunk is in; the metrics view hits it while its window never answers. Production builds
    // do not emit it, and the view is drawn as it should be.
    expectedConsoleErrors: ['This library called use() to suspend in a previous render'],
    data: [
      {
        path: cluster('metrics'),
        empty: {
          from: '2026-01-01T00:00:00Z',
          to: '2026-01-01T01:00:00Z',
          step: 'PT15S',
          truncated: false,
          series: [],
        },
      },
    ],
  },
  ...(['firing', 'history', 'rules'] as const).map((tab): RouteSpec => ({
    area: 'alerting',
    id: `alerts-${tab}`,
    path: cluster(`alerts?tab=${tab}`),
    data: [paged(cluster(`alerts/${tab}`)), ...(tab === 'rules' ? [paged('/channels')] : [])],
  })),
  {
    area: 'flow',
    id: 'flow',
    path: cluster('flow'),
    data: [
      {
        path: cluster('flow'),
        empty: { nodes: [], edges: [], measuring: false, sampleIntervalSeconds: 15, layers: [], assumptions: [] },
      },
    ],
  },
  stateless('flow', 'flow-table', cluster('flow?tab=table')),
  listing('triage', 'consumer-health', 'consumer-health'),
  ...(['flows', 'stuck', 'latency', 'expectations'] as const).map((tab): RouteSpec => ({
    area: 'rr',
    id: `rr-${tab}`,
    path: cluster(`rr?tab=${tab}`),
    data: [
      paged(cluster('rr/flows')),
      paged(cluster('rr/expectations')),
      { path: cluster('rr/stats'), empty: { addresses: [] } },
    ],
  })),
  { area: 'bulk', id: 'bulk', path: cluster('bulk'), data: [paged(cluster('bulk/runs'))] },
  // A run id nothing has: what a stale link shows.
  {
    area: 'bulk',
    id: 'bulk-run-unknown',
    path: cluster('bulk/00000000-0000-0000-0000-000000000000'),
    data: [{ path: cluster('bulk/runs/*') }],
    expectedStatus: [404],
  },
  { area: 'transfer', id: 'transfers', path: cluster('transfers'), data: [paged(cluster('transfers/runs'))] },
  {
    area: 'transfer',
    id: 'transfer-run-unknown',
    path: cluster('transfers/00000000-0000-0000-0000-000000000000'),
    data: [{ path: cluster('transfers/runs/*') }],
    expectedStatus: [404],
  },
  // Message search is an estate page (ADR-0274): the query lives in the address fragment, so a link opens a state.
  ...[
    { id: 'search', path: '/search' },
    { id: 'search-query', path: '/search#q=SELECT%20*%20FROM%20*%20WHERE%20priority%20%3E%202%20LIMIT%2050' },
    { id: 'search-count', path: '/search#q=SELECT%20cluster%2C%20COUNT(*)%20FROM%20*%20GROUP%20BY%20cluster' },
    { id: 'search-invalid', path: '/search#q=SELECT%20*%20FROM%20*%20WHERE%20nothing%20%3D%201' },
    { id: 'search-live', path: '/search#q=SELECT%20*%20FROM%20*&live=1' },
  ].map(({ id, path }): RouteSpec => ({
    area: 'sql',
    id,
    path,
    data: [
      { path: '/sql/catalogue' },
      paged('/sql/saved'),
      { path: '/sql/history?size=50', empty: { data: [], pageSize: 50, hasNext: false, next: null } },
    ],
  })),
  listing('resources', 'destinations', 'destinations'),
  listing('resources', 'consumers', 'consumers'),
  listing('resources', 'channels', 'channels'),
  listing('resources', 'connections', 'connections'),
  listing('resources', 'producers', 'producers'),
  {
    area: 'routes',
    id: 'routes',
    path: cluster('routes'),
    data: [paged(cluster('routes')), { path: cluster('artemis/config') }],
  },
  {
    area: 'setupreview',
    id: 'setup-review',
    path: cluster('setup-review'),
    data: [{ path: cluster('setup-review') }],
  },
  { area: 'unused', id: 'unused', path: cluster('unused'), data: [{ path: cluster('unused') }] },
  ...(
    [
      'addresses',
      'addressSettings',
      'securitySettings',
      'diverts',
      'bridges',
      'nodes',
      'history',
      'recommended',
    ] as const
  ).map((tab): RouteSpec => ({
    area: 'brokerconfig',
    id: `configuration-${tab}`,
    path: cluster(`artemis/configuration?tab=${tab}`),
    data: [{ path: cluster('artemis/config') }, paged(cluster('artemis/config/revisions'))],
  })),
  {
    area: 'brokerconfig',
    id: 'config-diff',
    path: cluster('artemis/config-diff'),
    data: [{ path: cluster('artemis/config-diff') }],
  },
  ...CLUSTER_SETTINGS_TABS.map((tab): RouteSpec => ({
    area: 'settings',
    id: `cluster-settings-${tab}`,
    path: cluster(`settings?tab=${tab}`),
    forbidden: true,
    scenes: { 'clusters-connection': CONNECTION_SCENES }[tab],
  })),
  // Supported features: only what is not available, and a search nothing matches (ADR-0258).
  {
    area: 'settings',
    id: 'cluster-settings-supported-features-unavailable',
    path: cluster('settings?tab=supported-features&filter=unavailable'),
    forbidden: true,
  },
  {
    area: 'settings',
    id: 'cluster-settings-supported-features-none',
    path: cluster(`settings?tab=supported-features&q=${NO_MATCH}`),
  },
  ...SETTINGS_TABS.map((tab): RouteSpec => ({
    area: 'settings',
    id: `settings-${tab.replace(/^settings-/, '')}`,
    path: `/settings?tab=${tab}`,
    data: [{ path: '/settings' }],
    forbidden: tab === 'approvals',
    scenes: { approvals: SETTINGS_DRAFT_SCENES }[tab],
  })),
  {
    area: 'settings',
    id: 'settings-search',
    path: '/settings?q=timeout',
    data: [{ path: '/settings' }],
  },
  { area: 'settings', id: 'settings-search-none', path: `/settings?q=${NO_MATCH}` },
  { area: 'settings', id: 'settings-modified', path: '/settings?modified=true', data: [{ path: '/settings' }] },
  { area: 'settings', id: 'settings-pending', path: '/settings?tab=approvals', auth: 'requester' },

  // Operations, approval requests, the inbox and the bell
  {
    area: 'approvals',
    id: 'operations',
    path: '/operations',
    data: [{ path: '/operations', empty: { data: [], pageSize: 50, hasNext: false, next: null } }],
    filter: '?show=wrong',
  },
  {
    area: 'approvals',
    id: 'approvals',
    path: '/operations?tab=waiting',
    data: [heldList('/held-operations')],
    scenes: BELL_SCENES,
  },
  {
    area: 'approvals',
    id: 'approvals-mine',
    path: '/operations?tab=mine',
    auth: 'requester',
    data: [{ path: '/operations', empty: { data: [], pageSize: 50, hasNext: false, next: null } }],
  },
  ...HELD_STATES.flatMap((state): RouteSpec[] =>
    (['admin', 'requester'] as const).map((auth) => ({
      area: 'approvals',
      id: `approval-${state.toLowerCase()}-${auth}`,
      path: `/operations/:held:${state}`,
      auth,
      data: [{ path: '/held-operations/*' }],
    })),
  ),
  stateless('approvals', 'approval-missing', '/operations/00000000-0000-4000-8000-000000000000', {
    expectedStatus: [404],
  }),
  {
    area: 'approvals',
    id: 'inbox',
    path: '/inbox',
    data: [{ path: '/inbox', empty: { data: [], pageSize: 30, hasNext: false, next: null } }],
    filter: '?filter=unread',
  },
  {
    area: 'approvals',
    id: 'held-toast',
    path: cluster(`subscriptions/${HELD_QUEUE}/messages`),
    auth: 'requester',
    scenes: HELD_TOAST_SCENES,
  },
  { area: 'approvals', id: 'inbox-requester', path: '/inbox', auth: 'requester', scenes: BELL_SCENES },
  // Run with `rahdar.gate.break-glass` set in Rahdar's environment: every page shows the banner.
  { area: 'breakglass', id: 'break-glass-admin', path: cluster('subscriptions') },
  { area: 'breakglass', id: 'break-glass-requester', path: '/operations?tab=mine', auth: 'requester' },
  {
    area: 'approvals',
    id: 'account-requests',
    path: '/account',
    auth: 'requester',
    data: [heldList('/held-operations')],
  },
  {
    area: 'events',
    id: 'events',
    path: cluster('events'),
    data: [{ path: cluster('events'), empty: { ...page, count: 0, dropped: 0 } }],
    filter: `?address=${NO_MATCH}`,
  },
  {
    area: 'audit',
    id: 'audit',
    path: cluster('audit'),
    data: [paged(cluster('audit'))],
    filter: `?user=${NO_MATCH}`,
    forbidden: true,
  },
];
