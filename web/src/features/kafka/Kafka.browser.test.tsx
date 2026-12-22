import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import { onlineManager, QueryClient, QueryClientProvider } from '@tanstack/react-query';
import {
  createMemoryHistory,
  createRootRoute,
  createRoute,
  createRouter,
  RouterProvider,
} from '@tanstack/react-router';
import { render, screen } from '@testing-library/react';
import type { ReactNode } from 'react';

import { cursorPaged } from '../../kernel/api/paging.ts';
import { axeViolations, contentWidth, Frame, SCHEMES, settle, Themed, type Scheme } from '../../test/browser.tsx';
import { operationKeys } from '../../kernel/operations/api.ts';
import { operationDetail } from '../../kernel/operations/fixtures.ts';
import { AclsView } from './AclsView.tsx';
import {
  keys,
  type Acl,
  type GroupDetail,
  type GroupSummary,
  type ResetPreview,
  type TopicConfig,
  type Transaction,
} from './api.ts';
import { schemaKeys, type SchemaSubject } from './schemasApi.ts';
import { GroupsView } from './GroupsView.tsx';
import { GroupView } from './GroupView.tsx';
import { OffsetResetView } from './OffsetResetView.tsx';
import { TopicConfigView } from './TopicConfigView.tsx';
import { SubjectView } from './SubjectView.tsx';
import { TransactionsView } from './TransactionsView.tsx';

/**
 * The Kafka views as Chromium lays them out and a keyboard walks them: every state is seeded into the query
 * cache (there is no network), checked for accessibility in both colour schemes and for a page that stays
 * inside its box at the width of a 1280 px window.
 */

beforeAll(() => onlineManager.setOnline(false));
afterAll(() => onlineManager.setOnline(true));

const LONG = 'customer-order-fulfilment-backlog-on-the-eu-west-primary-consumer-group-v2';

const SUBJECT: SchemaSubject = {
  name: 'orders-value',
  type: 'AVRO',
  compatibility: 'BACKWARD',
  compatibilityNote: null,
  schemaText: JSON.stringify({
    type: 'record',
    name: 'Order',
    fields: [
      { name: 'id', type: 'string' },
      { name: 'total', type: 'double' },
    ],
  }),
  versions: [
    { id: 7, version: 1, type: 'AVRO', schema: '{}', deleted: false },
    { id: 8, version: 2, type: 'AVRO', schema: '{}', deleted: true },
  ],
};

const exact = (value: number) => ({ value, accuracy: 'EXACT' as const, reason: null, breakdown: false });

const GROUPS: GroupSummary[] = [
  { id: LONG, type: 'classic', state: 'STABLE', members: 12, lag: exact(1_234_567) },
  {
    id: 'billing',
    type: 'consumer',
    state: 'PREPARING_REBALANCE',
    members: 3,
    lag: { value: 12400, accuracy: 'ESTIMATE', reason: 'Two partitions have no committed offset.', breakdown: true },
  },
  {
    id: 'shares',
    type: 'share',
    state: 'EMPTY',
    members: 0,
    lag: { value: null, accuracy: 'UNAVAILABLE', reason: 'A share group has no lag.', breakdown: false },
    readOnly: 'Share group offsets cannot be reset.',
  },
];

const GROUP: GroupDetail = {
  id: 'billing',
  type: 'classic',
  state: 'EMPTY',
  members: [],
  sampledAt: '2026-10-28T09:00:00Z',
  topics: [
    {
      topic: LONG,
      deleted: false,
      partitions: [
        { partition: 0, committed: 10, end: 100, lag: 90 },
        { partition: 1, end: 50, reason: 'No offset has been committed here.' },
      ],
    },
    { topic: 'old-orders', deleted: true, partitions: [{ partition: 0, committed: 5, end: 5, lag: 0 }] },
  ],
};

const RESET: ResetPreview = {
  partitions: [
    { topic: LONG, partition: 0, current: 10, next: 0, skipped: 0, reread: 10 },
    { topic: LONG, partition: 1, next: 0, skipped: 0, reread: 0, note: 'It has no committed offset now.' },
  ],
  members: [],
  etag: 'e',
};

const CONFIG: TopicConfig = {
  internal: false,
  entries: [
    {
      name: 'retention.ms',
      value: '604800000',
      source: 'TOPIC',
      defaultValue: '604800000',
      readOnly: false,
      sensitive: false,
      unit: 'ms',
    },
    { name: 'ssl.key.password', value: null, source: 'STATIC', readOnly: false, sensitive: true },
    {
      name: 'message.format.version',
      value: '3.0',
      source: 'STATIC',
      defaultValue: '3.0',
      readOnly: true,
      sensitive: false,
    },
  ],
};

const ACL: Acl = {
  principal: 'User:app',
  host: '*',
  operation: 'read',
  permission: 'allow',
  resourceType: 'topic',
  pattern: 'literal',
  name: LONG,
};

const TRANSACTIONS: Transaction[] = [
  {
    id: 'payments-1',
    state: 'Ongoing',
    startedAt: '2026-10-28T08:00:00Z',
    timeoutMs: 60_000,
    hanging: true,
    blocked: [{ topic: 'payments', partition: 2 }],
  },
  { id: 'audit-7', state: 'Empty', startedAt: null, timeoutMs: 60_000, hanging: false, blocked: [] },
];

type Seed = (client: QueryClient) => void;

interface Case {
  name: string;
  route: string;
  path: string;
  element: ReactNode;
  seed: Seed;
}

const infinite = <T,>(items: T[], extra: object = {}) => ({
  pages: [{ data: items, pageSize: 50, hasNext: false, next: null, ...extra }],
  pageParams: [undefined],
});

const CASES: Case[] = [
  {
    name: 'groups',
    route: '/clusters/$clusterId/kafka/groups',
    path: '/clusters/k1/kafka/groups',
    element: <GroupsView />,
    seed: (c) => c.setQueryData(keys.groups('k1', {}), infinite(GROUPS)),
  },
  {
    name: 'no groups',
    route: '/clusters/$clusterId/kafka/groups',
    path: '/clusters/k1/kafka/groups',
    element: <GroupsView />,
    seed: (c) => c.setQueryData(keys.groups('k1', {}), infinite([])),
  },
  {
    name: 'a group',
    route: '/clusters/$clusterId/kafka/groups/$group',
    path: '/clusters/k1/kafka/groups/billing',
    element: <GroupView />,
    seed: (c) => c.setQueryData(keys.group('k1', 'billing'), GROUP),
  },
  {
    name: 'an offset reset',
    route: '/clusters/$clusterId/kafka/groups/$group/reset',
    path: '/clusters/k1/kafka/groups/billing/reset?to=earliest',
    element: <OffsetResetView />,
    seed: (c) => {
      c.setQueryData(keys.group('k1', 'billing'), GROUP);
      c.setQueryData(
        [...keys.group('k1', 'billing'), 'plan', { topics: [LONG], to: 'earliest', value: undefined }],
        RESET,
      );
    },
  },
  {
    name: 'an offset reset that ran',
    route: '/clusters/$clusterId/kafka/groups/$group/reset',
    path: '/clusters/k1/kafka/groups/billing/reset?done=op-1',
    element: <OffsetResetView />,
    seed: (c) => {
      c.setQueryData(keys.group('k1', 'billing'), GROUP);
      c.setQueryData(
        operationKeys.detail('op-1'),
        operationDetail(
          { display: [{ label: 'Group', from: null, to: 'billing' }] },
          { id: 'op-1', type: 'subscription.seek', state: 'SUCCEEDED' },
        ),
      );
    },
  },
  {
    name: 'a topic configuration',
    route: '/clusters/$clusterId/kafka/topics/$topic/config',
    path: '/clusters/k1/kafka/topics/orders/config',
    element: <TopicConfigView />,
    seed: (c) => c.setQueryData(keys.config('k1', 'orders'), CONFIG),
  },
  {
    name: 'a schema subject',
    route: '/clusters/$clusterId/kafka/schemas/$subject',
    path: '/clusters/k1/kafka/schemas/orders-value',
    element: <SubjectView />,
    seed: (c) => c.setQueryData(schemaKeys.subject('k1', 'orders-value'), SUBJECT),
  },
  {
    name: 'ACLs',
    route: '/clusters/$clusterId/kafka/acls',
    path: '/clusters/k1/kafka/acls',
    element: <AclsView />,
    seed: (c) => c.setQueryData(keys.acls('k1', {}), infinite([ACL], { available: true })),
  },
  {
    name: 'ACLs without an authoriser',
    route: '/clusters/$clusterId/kafka/acls',
    path: '/clusters/k1/kafka/acls',
    element: <AclsView />,
    seed: (c) =>
      c.setQueryData(
        keys.acls('k1', {}),
        infinite([], { available: false, reason: 'The cluster runs without an authorizer.' }),
      ),
  },
  {
    name: 'transactions',
    route: '/clusters/$clusterId/kafka/transactions',
    path: '/clusters/k1/kafka/transactions',
    element: <TransactionsView />,
    seed: (c) => c.setQueryData(keys.transactions('k1'), cursorPaged(TRANSACTIONS)),
  },
];

async function mount(c: Case, scheme: Scheme, width = contentWidth(1280)) {
  const root = createRootRoute({
    component: () => (
      <Frame width={width} height={900}>
        {c.element}
      </Frame>
    ),
  });
  const page = createRoute({ getParentRoute: () => root, path: c.route });
  const router = createRouter({
    routeTree: root.addChildren([page]),
    history: createMemoryHistory({ initialEntries: [c.path] }),
  });
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  c.seed(client);
  const view = render(
    <Themed scheme={scheme}>
      <QueryClientProvider client={client}>
        <RouterProvider router={router} />
      </QueryClientProvider>
    </Themed>,
  );
  await screen.findByRole('heading', { level: 1 });
  await settle(() => `${document.body.scrollHeight}`);
  return view;
}

describe.each(SCHEMES)('the Kafka views in the %s scheme', (scheme) => {
  it.each(CASES)('$name is axe-clean and inside its box', async (c) => {
    const { container } = await mount(c, scheme);
    expect(await axeViolations(container)).toEqual([]);
    const frame = container.querySelector<HTMLElement>(':scope > div')!;
    expect(frame.scrollWidth).toBeLessThanOrEqual(frame.clientWidth);
  });
});
