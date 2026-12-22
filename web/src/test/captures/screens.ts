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

export const SCREENS = {
  dashboard: '/',
  overview: `/clusters/${CLUSTER_IDS['eu-west-artemis']}`,
  subscriptions: `/clusters/${CLUSTER_IDS['eu-west-artemis']}/subscriptions?sort=-depth`,
  messages: `/clusters/${CLUSTER_IDS['us-east-kafka']}/subscriptions/${encodeURIComponent(BROWSED)}/messages?from=latest`,
  queue: `/clusters/${CLUSTER_IDS['eu-west-artemis']}/subscriptions/DLQ/messages`,
  alert: '/alerts/9041',
} as const;

export type ScreenName = keyof typeof SCREENS;
