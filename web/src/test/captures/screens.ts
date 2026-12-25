/**
 * The screens that are captured, and the instant they are all seen at. Imported by the page
 * (`main.tsx`) and by the runner (`scripts/captures.ts`), so it imports nothing itself.
 */

/** The estate's clock: every time in `data.ts` counts back from here, and the browser's `Date` stands still at it. */
export const NOW_ISO = '2026-12-18T14:07:20Z';

export const CLUSTER_IDS = {
  'eu-west-artemis': '0198c1a0-0000-7000-8000-000000000001',
  'us-east-kafka': '0198c1a0-0000-7000-8000-000000000002',
  'ap-south-rabbitmq': '0198c1a0-0000-7000-8000-000000000003',
  'eu-north-activemq': '0198c1a0-0000-7000-8000-000000000004',
} as const;

/** The group on the topic whose messages are browsed. */
export const BROWSED = 'kafka.group-topic/fulfilment/orders';

/** The queue whose messages are browsed. */
export const QUEUED = 'artemis.queue/DLQ';

/** The policy whose page, form and deletion are captured, and the request that waits for a decision. */
export const POLICY = '0198c1a0-0000-7000-8000-0000000000b1';
export const WAITING_REQUEST = '0198c1a0-0000-7000-8000-0000000000d2';

/** The legal hold whose page and release are captured. */
export const LEGAL_HOLD = '0198c1a0-0000-7000-8000-0000000000c1';

/** The policy that an imported file deletes. */
export const IMPORT_DELETES = '0198c1a0-0000-7000-8000-0000000000b9';

/** The plugin that decides about approvals, where one does. */
export const DECIDING_PLUGIN = 'acme-gate';

/** The board that is captured. */
export const BOARD = '0198c1a0-0000-7000-8000-0000000000f8';

export const SCREENS = {
  dashboard: '/',
  board: `/boards/${BOARD}`,
  outlook: '/outlook',
  overview: `/clusters/${CLUSTER_IDS['eu-west-artemis']}`,
  subscriptions: `/clusters/${CLUSTER_IDS['eu-west-artemis']}/subscriptions?sort=-depth`,
  messages: `/clusters/${CLUSTER_IDS['us-east-kafka']}/subscriptions/${encodeURIComponent(BROWSED)}/messages?from=latest`,
  queue: `/clusters/${CLUSTER_IDS['eu-west-artemis']}/subscriptions/DLQ/messages`,
  audit: `/clusters/${CLUSTER_IDS['eu-west-artemis']}/audit`,
  events: `/clusters/${CLUSTER_IDS['eu-west-artemis']}/events`,
  'dead-letters': `/clusters/${CLUSTER_IDS['eu-west-artemis']}/dead-letters`,
  alert: '/alerts/9041',
  connectors: `/clusters/${CLUSTER_IDS['us-east-kafka']}/kafka/connect`,
  'connectors-one': `/clusters/${CLUSTER_IDS['us-east-kafka']}/kafka/connect/orders-to-warehouse`,
  approvals: '/admin?tab=approvals',
  'approvals-new': '/admin/approvals/new?from=destructive',
  'approvals-policy': `/admin/approvals/${POLICY}`,
  'approvals-import': '/admin/approvals/import',
  'approvals-edit': `/admin/approvals/${POLICY}/edit`,
  'approvals-request': `/operations/${WAITING_REQUEST}`,
  'approval-notices': '/settings?tab=alerting-approval-notices',
  'approval-plugin': `/admin?tab=plugins&plugin=${DECIDING_PLUGIN}`,
  holds: '/admin?tab=legal-holds',
  'holds-released': '/admin?tab=legal-holds&view=released',
  'holds-one': `/admin/legal-holds/${LEGAL_HOLD}`,
  'holds-new': '/admin/legal-holds/new?user=jonas.weber&from=2026-06-01T00:00:00Z&to=2026-08-31T12:00:00Z',
  'holds-audit': `/clusters/${CLUSTER_IDS['us-east-kafka']}/audit`,
  'holds-data': '/admin?tab=data',
  certificates: '/admin?tab=certificates',
  integrity: '/admin?tab=integrity',
  'service-accounts': '/admin?tab=service-accounts',
  destinations: '/admin?tab=destinations',
  'destinations-one': '/admin/audit-destinations/0198c1a0-0000-7000-8000-0000000000f1',
  'destinations-edit': '/admin/audit-destinations/0198c1a0-0000-7000-8000-0000000000f1/edit',
  'destinations-syslog': '/admin/audit-destinations/new',
  'destinations-webhook': '/admin/audit-destinations/new?kind=WEBHOOK',
  'destinations-splunk': '/admin/audit-destinations/new?kind=SPLUNK_HEC',
  'destinations-elastic': '/admin/audit-destinations/new?kind=ELASTIC',
} as const;

export type ScreenName = keyof typeof SCREENS;
