import { afterEach, describe, expect, it, vi } from 'vitest';
import { ledger } from '../../test/features.ts';
import { http, HttpResponse } from 'msw';
import { act, cleanup, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { holdButton } from '../../test/hold.ts';
import { notifications } from '@mantine/notifications';

import { renderWithProviders } from '../../test/render.tsx';
import { EventSourceStub, server } from '../../test/setup.ts';
import { KAFKA_KINDS, KAFKA_SYSTEM } from '../../test/wire.ts';
import * as downloads from '../../ui/download.ts';
import { browseAddress, browseOf, formatResume, messageQuery, orderLogRecords } from './partitionBrowse.ts';

let searchState: Record<string, unknown> = {};
const searchListeners = new Set<() => void>();
afterEach(() => {
  searchState = {};
  act(() => notifications.clean());
});

vi.mock('@tanstack/react-router', async (importOriginal) => {
  const { useSyncExternalStore } = await import('react');
  return {
    ...(await importOriginal<typeof import('@tanstack/react-router')>()),
    useParams: () => ({ clusterId: 'k1', subscriptionName: 'orders' }),
    useSearch: () =>
      useSyncExternalStore(
        (listener) => {
          searchListeners.add(listener);
          return () => searchListeners.delete(listener);
        },
        () => searchState,
      ),
    useNavigate: () => (options: { search?: unknown }) => {
      if (typeof options.search === 'function') searchState = options.search(searchState);
      searchListeners.forEach((listener) => listener());
    },
    Link: ({ children, 'aria-current': current }: { children: React.ReactNode; 'aria-current'?: boolean }) => (
      <a href="#there" aria-current={current}>
        {children}
      </a>
    ),
  };
});

const { MessagesView } = await import('./MessagesView.tsx');
const { isPartitionedLog } = await import('./logShape.ts');

function record(offset: number, extra: Record<string, unknown> = {}) {
  return {
    position: String(offset),
    partition: 0,
    type: 0,
    durable: true,
    priority: 0,
    timestamp: 1_790_000_000_000,
    expiration: 0,
    size: 12,
    bodyPreview: `value-${offset}`,
    bodyTruncated: false,
    propertyCount: 0,
    redactions: [],
    tombstone: false,
    ...extra,
  };
}

/** A merged page has no single partition and no single next offset. */
function mergedLog(extra: Record<string, unknown> = {}) {
  return {
    partition: null,
    start: 0,
    end: 0,
    next: null,
    retentionMoved: false,
    uncommittedHidden: true,
    subscriptionPosition: null,
    resume: null,
    ...extra,
  };
}

/** One partition, with its own start and end. */
function focusedLog(partition: number, extra: Record<string, unknown> = {}) {
  return {
    partition,
    start: 0,
    end: 900,
    next: null,
    retentionMoved: false,
    uncommittedHidden: true,
    resume: null,
    ...extra,
  };
}

/** The data columns, in the order the grid announces them. */
function dataHeaders(): string[] {
  return screen
    .getAllByRole('columnheader')
    .slice(1)
    .map((header) => (header.textContent ?? '').replace(/\s+/g, ' ').trim())
    .filter((name) => name !== '' && name !== 'Actions');
}

/** The rows alone: the open record repeats what its row says. */
const list = () => within(screen.getByRole('grid', { name: 'Messages' }));
const listed = (text: string) => waitFor(() => list().getByText(text));
const openRecord = () => within(screen.getByRole('region', { name: 'The open record' }));

/** A group on a topic, as the listing answers with it. */
const group = (name: string, topic = 'orders', extra: Record<string, unknown> = {}) => ({
  id: `kafka.group-topic/${name}/${topic}`,
  kind: 'kafka.group-topic',
  kindLabel: { singular: 'Group on topic', plural: 'Groups on topics' },
  name,
  destination: `kafka.topic/${topic}`,
  nativeAttributes: {},
  allowedActions: [],
  backlog: { value: 12, accuracy: 'ESTIMATE', reason: null, breakdown: true },
  totalConsumerCount: 2,
  totalDeliveringCount: 0,
  totalScheduledCount: 0,
  nodesPresent: 1,
  nodesTotal: 1,
  perNode: [],
  ...extra,
});

/** A Kafka cluster whose browse answers with `answer(url)`; every request is recorded. */
function mockKafka(answer: (url: URL) => object, others: object[] = []) {
  const seen: URL[] = [];
  server.use(
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'op',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['*'] }],
      }),
    ),
    http.get('*/api/v1/clusters/k1', () =>
      HttpResponse.json({
        id: 'k1',
        name: 'events',
        description: null,
        system: KAFKA_SYSTEM,
        topology: { clusterId: 'k1', nodes: [] },
        kinds: KAFKA_KINDS,
        features: ledger({}, {}, 'kafka'),
        health: {
          clusterId: 'k1',
          level: 'OK',
          liveEndpointNames: [],
          splitBrain: 'NONE',
          replicationBehind: false,
          notes: [],
        },
      }),
    ),
    // The topic a subscription reads is its destination: following and producing act on that resource.
    http.get('*/api/v1/clusters/k1/subscriptions', () =>
      HttpResponse.json({
        data: [group('fulfilment', 'orders', { id: 'kafka.group-topic/orders' }), ...others],
        page: 1,
        pageSize: 50,
        count: 1 + others.length,
        hasNext: false,
      }),
    ),
    http.get('*/api/v1/clusters/k1/resources/kafka.group-topic/orders/messages', ({ request }) => {
      const url = new URL(request.url);
      seen.push(url);
      return HttpResponse.json(answer(url));
    }),
  );
  return seen;
}

const page = (data: object[], log: object | null = null) => ({
  data,
  count: data.length,
  page: 1,
  pageSize: 200,
  hasNext: false,
  node: 'n1',
  log,
});

describe('isPartitionedLog', () => {
  it('knows a Kafka group on a topic is a log before the cluster kinds have loaded', () => {
    expect(isPartitionedLog('kafka.group-topic', undefined)).toBe(true);
    expect(isPartitionedLog('artemis.queue', undefined)).toBe(false);
    expect(isPartitionedLog('kafka.group-topic', [{ id: 'kafka.group-topic', partitioned: false }])).toBe(false);
  });
});

describe('MessagesView filtering a log', () => {
  it('sends the filter, says what the scan read, and says how much more may match', async () => {
    searchState = { filter: "key = 'a'" };
    const seen = mockKafka(() => ({
      ...page([record(1200, { partition: 3 })], focusedLog(3)),
      filterDialect: 'rahdar',
      scan: { scanned: 5000, matched: 12, exhausted: false, partitions: [{ partition: 3, from: 1200, to: 6199 }] },
    }));
    renderWithProviders(<MessagesView />);
    expect(
      await screen.findByText('Scanned offsets 1,200–6,199 of partition 3: 12 matches. More may match after 6,199'),
    ).toBeInTheDocument();
    expect(seen[0].searchParams.get('filter')).toBe("key = 'a'");
  });

  it('says a scan across partitions and a scan to the end of the log', async () => {
    searchState = { filter: 'size > 1' };
    mockKafka(() => ({
      ...page([record(1)], mergedLog()),
      filterDialect: 'rahdar',
      scan: {
        scanned: 5000,
        matched: 3,
        exhausted: false,
        partitions: Array.from({ length: 12 }, (_, p) => ({ partition: p, from: 0, to: 9 })),
      },
    }));
    renderWithProviders(<MessagesView />);
    expect(
      await screen.findByText('Scanned 5,000 records across 12 partitions: 3 matches. More may match.'),
    ).toBeInTheDocument();
    cleanup();
    mockKafka(() => ({
      ...page([record(1)], mergedLog()),
      filterDialect: 'rahdar',
      scan: { scanned: 40, matched: 1, exhausted: true, partitions: [{ partition: 0, from: 0, to: 39 }] },
    }));
    renderWithProviders(<MessagesView />);
    expect(await screen.findByText(/Scanned to the end of the log/)).toBeInTheDocument();
  });

  it('is filtered-empty, states the range and clears the filter', async () => {
    searchState = { filter: "key = 'zzz'" };
    mockKafka(() => ({
      ...page([], mergedLog()),
      filterDialect: 'rahdar',
      scan: { scanned: 5000, matched: 0, exhausted: false, partitions: [{ partition: 0, from: 0, to: 4999 }] },
    }));
    renderWithProviders(<MessagesView />);
    expect(await screen.findByText('No record in the scanned range matched')).toBeInTheDocument();
    expect(screen.getByText(/read offsets 0–4,999 of partition 0/)).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Clear filters' }));
    expect(screen.getByRole('textbox', { name: 'Filter (SQL WHERE)' })).toHaveValue('');
  });

  it.each([
    [400, 'invalid-filter', 'Unexpected token near "AND"'],
    [403, 'filter-masked-field', 'The field props.ssn is masked for you'],
  ])('shows a %i %s problem beside the field', async (status, type, detail) => {
    searchState = { filter: 'bad' };
    server.use(
      http.get('*/api/v1/auth/me', () =>
        HttpResponse.json({
          id: 'u1',
          username: 'op',
          mustChangePassword: false,
          grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['*'] }],
        }),
      ),
    );
    mockKafka(() => ({}));
    server.use(
      http.get('*/api/v1/clusters/k1/resources/kafka.group-topic/orders/messages', () =>
        HttpResponse.json({ type: `https://rahdar/problems/${type}`, title: 'Refused', status, detail }, { status }),
      ),
    );
    renderWithProviders(<MessagesView />);
    const field = await screen.findByRole('textbox', { name: 'Filter (SQL WHERE)' });
    await waitFor(() =>
      expect(field).toHaveAccessibleDescription(new RegExp(detail.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'))),
    );
    expect(await screen.findByText('The filter was not applied')).toBeInTheDocument();
  });
});

describe('MessagesView refused filter', () => {
  it('names the unexpected token, its position and a near column beside the field', async () => {
    searchState = { filter: 'sizee > 1' };
    mockKafka(() => ({}));
    server.use(
      http.get('*/api/v1/clusters/k1/resources/kafka.group-topic/orders/messages', () =>
        HttpResponse.json(
          {
            type: 'https://rahdar/problems/invalid-filter',
            title: 'Refused',
            status: 400,
            detail: 'The filter is not valid at position 1: unexpected sizee.',
            suggestion: 'size',
          },
          { status: 400 },
        ),
      ),
    );
    renderWithProviders(<MessagesView />);
    const field = await screen.findByRole('textbox', { name: 'Filter (SQL WHERE)' });
    await waitFor(() =>
      expect(field).toHaveAccessibleDescription(/at position 1: unexpected sizee\. Did you mean size\?/),
    );
  });
});

describe('MessagesView exporting a log page', () => {
  it('shows the header count and exports exactly the rows in view, stating masked values stay masked', async () => {
    mockKafka(() => page([record(10, { headerCount: 2 }), record(11, { headerCount: 0 })], mergedLog()));
    const spy = vi.spyOn(downloads, 'download').mockImplementation(() => {});
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);
    expect(await listed('value-10')).toBeInTheDocument();
    // The open record lists its headers; with the pane closed the rows count them.
    await user.click(screen.getByRole('button', { name: 'Close No key' }));
    expect(screen.getByRole('columnheader', { name: /Headers/ })).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Actions' }));
    expect(await screen.findByText(/Masked values stay masked in the file/)).toBeInTheDocument();
    await user.click(await screen.findByRole('menuitem', { name: 'CSV' }));

    const [name, body] = spy.mock.calls[0];
    expect(name).toBe('orders-records.csv');
    expect(String(body).split('\r\n')).toHaveLength(3);
    spy.mockRestore();
  });
});

describe('MessagesView the toolbar of a group', () => {
  it('keeps Follow in the toolbar and Export in its actions, and says how far each group is behind above it', async () => {
    mockKafka(() => page([record(1)], mergedLog()), [group('analytics', 'orders', { totalConsumerCount: 0 })]);
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);
    await listed('value-1');

    const toolbar = screen.getByRole('group', { name: 'Message filters' });
    expect(within(toolbar).getByRole('switch', { name: 'Follow' })).toBeInTheDocument();
    await user.click(within(toolbar).getByRole('button', { name: 'Actions' }));
    expect(within(await screen.findByRole('group', { name: 'Export' })).getAllByRole('menuitem')).toHaveLength(2);
    await user.keyboard('{Escape}');

    const groups = await screen.findByRole('region', { name: 'Groups on orders' });
    const [first, second] = within(groups).getAllByRole('listitem');
    // What nobody reads comes first, and the group the page was opened from is marked.
    expect(first).toHaveTextContent(/analytics.*≈\s12.*No members/);
    expect(second).toHaveTextContent(/fulfilment.*≈\s12.*2 members/);
    expect(within(second).getByRole('link')).toHaveAttribute('aria-current', 'true');
    // One scale for all of them, not one under each.
    expect(within(groups).getAllByText('1M')).toHaveLength(1);
    expect(groups.compareDocumentPosition(toolbar) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it("never lists another topic's group, though the listing finds topics whose names hold this one's", async () => {
    mockKafka(
      () => page([record(1)], mergedLog()),
      [
        group('retrier', 'orders.dlq'),
        group('orders', 'payments'),
        ...Array.from({ length: 7 }, (_, i) => group(`reader-${i}`)),
      ],
    );
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);

    const groups = await screen.findByRole('region', { name: 'Groups on orders' });
    expect(within(groups).queryByText('retrier')).not.toBeInTheDocument();
    expect(within(groups).queryByText('orders')).not.toBeInTheDocument();
    await user.click(within(groups).getByRole('button', { name: /more groups?$/ }));
    expect(within(groups).getAllByRole('listitem')).toHaveLength(8);
    expect(within(groups).queryByText('retrier')).not.toBeInTheDocument();
  });

  it('says when the groups could not be read, instead of leaving them out', async () => {
    mockKafka(() => page([record(1)], mergedLog()));
    server.use(
      http.get('*/api/v1/clusters/k1/subscriptions', ({ request }) =>
        new URL(request.url).searchParams.get('size') === '500'
          ? HttpResponse.json({ title: 'Listing failed', detail: 'No node answered.' }, { status: 502 })
          : HttpResponse.json({
              data: [group('fulfilment', 'orders', { id: 'kafka.group-topic/orders' })],
              page: 1,
              pageSize: 50,
              count: 1,
              hasNext: false,
            }),
      ),
    );
    renderWithProviders(<MessagesView />);
    expect(await screen.findByText(/The groups of orders could not be read/)).toBeInTheDocument();
  });
});

describe('MessagesView producing to a log', () => {
  it('offers Produce in place of Send, and opens the produce dialog', async () => {
    mockKafka(() => page([record(1)], mergedLog()));
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);
    await listed('value-1');
    expect(screen.queryByRole('button', { name: 'Send' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Produce' }));
    expect(await screen.findByRole('dialog', { name: 'Produce to orders' })).toBeInTheDocument();
  });

  it('keeps Produce visible but disabled, with a reachable reason, without message:produce', async () => {
    mockKafka(() => page([record(1)], mergedLog()));
    server.use(
      http.get('*/api/v1/auth/me', () =>
        HttpResponse.json({
          id: 'u2',
          username: 'viewer',
          mustChangePassword: false,
          grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['message:read'] }],
        }),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);
    await listed('value-1');
    await waitFor(() => expect(screen.getByRole('button', { name: 'Produce' })).toBeDisabled());
    await user.click(screen.getByRole('button', { name: 'Why producing a record is unavailable' }));
    expect(await screen.findByText(/Produce records/)).toBeInTheDocument();
  });
});

describe('MessagesView following a log', () => {
  const tailRoute = '*/api/v1/clusters/k1/resources/kafka.topic/orders/messages/tail';
  const push = (type: string, data: unknown) => act(() => EventSourceStub.emit(type, data));

  async function startFollowing() {
    mockKafka(() => page([record(1)], mergedLog()));
    server.use(http.post(tailRoute, () => HttpResponse.json({ ticket: 't-1', partitions: [0, 1] })));
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);
    await listed('value-1');
    await user.click(screen.getByRole('switch', { name: 'Follow' }));
    await waitFor(() => expect(EventSourceStub.instances).toHaveLength(1));
    return user;
  }

  it('follows from the end, lists arriving records, and says when it is behind or retention removed records', async () => {
    await startFollowing();
    expect(await screen.findByText('Following live')).toBeInTheDocument();
    expect(screen.getByText('Waiting for new records')).toBeInTheDocument();
    expect(list().queryByText('value-1')).not.toBeInTheDocument();

    push('record', { row: record(50, { partition: 1, bodyPreview: 'live-50' }), headers: [] });
    expect(await listed('live-50')).toBeInTheDocument();

    push('behind', { partition: 1, lag: 900 });
    expect(await screen.findByText('Behind by 900 records on partition 1')).toBeInTheDocument();
    expect(screen.queryByText('Following live')).not.toBeInTheDocument();
    push('gap', { partition: 0, from: 10, to: 19, lost: 10 });
    expect(await screen.findByText('Retention removed 10 records on partition 0, offsets 10–19')).toBeInTheDocument();
  });

  it('pauses with the count waiting and shows them on resume', async () => {
    const user = await startFollowing();
    push('record', { row: record(50, { bodyPreview: 'live-50' }), headers: [] });
    await listed('live-50');
    await user.click(screen.getByRole('button', { name: 'Pause' }));
    push('record', { row: record(51, { bodyPreview: 'live-51' }), headers: [] });
    expect(await screen.findByText('Paused · 1 waiting')).toBeInTheDocument();
    expect(list().queryByText('live-51')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /Resume/ }));
    expect(await listed('live-51')).toBeInTheDocument();
  });

  it('closes the stream when follow is turned off', async () => {
    const user = await startFollowing();
    await user.click(screen.getByRole('switch', { name: 'Follow' }));
    expect(EventSourceStub.instances[0].readyState).toBe(2);
    expect(await listed('value-1')).toBeInTheDocument();
  });

  it('explains a refusal for too many partitions and offers one partition', async () => {
    mockKafka(() => page([record(1)], mergedLog()));
    server.use(
      http.post(tailRoute, () =>
        HttpResponse.json(
          {
            title: 'Refused',
            detail: 'The topic has 80 partitions and a tail follows at most 64. Choose one partition to follow.',
          },
          { status: 400 },
        ),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);
    await listed('value-1');
    await user.click(screen.getByRole('switch', { name: 'Follow' }));
    expect(await screen.findByText(/follows at most 64/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Follow partition 0' }));
    expect(searchState.partition).toBe(0);
  });
});

describe('MessagesView on a partitioned log', () => {
  it('default browse that is not locked to a single partition; rows from at least two partitions in one result; Written, Key, the partition with the offset, Body, and the size once no record is open beside the list; requested page size still 200; tombstone text, the disabled selector reason, and the committed-only notice still present', async () => {
    const seen = mockKafka(() =>
      page(
        [
          record(10, { partition: 2, bodyPreview: 'value-0' }),
          record(11, { partition: 7, tombstone: true, bodyPreview: null }),
        ],
        mergedLog(),
      ),
    );
    renderWithProviders(<MessagesView />);

    expect(await listed('value-0')).toBeInTheDocument();
    expect(list().getByText('Tombstone (no value)')).toBeInTheDocument();
    expect(seen[0].searchParams.has('partition')).toBe(false);
    expect(seen[0].searchParams.get('from')).toBe('earliest');
    expect(seen[0].searchParams.get('size')).toBe('200');
    expect(seen[0].searchParams.has('filter')).toBe(false);
    expect(seen[0].searchParams.has('at')).toBe(false);
    // The open record says its size; the list says it once the record is closed.
    const written = expect.stringMatching(/^Written/);
    const place = expect.stringMatching(/^Part(ition,|\.) (o|O)ffset$/);
    expect(dataHeaders()).toEqual([written, 'Key', place, 'Body']);
    const zero = list().getByText('value-0').closest('[role="row"]') as HTMLElement;
    const one = list().getByText('Tombstone (no value)').closest('[role="row"]') as HTMLElement;
    expect(within(zero).getByRole('gridcell', { name: '2 10' })).toBeInTheDocument();
    expect(within(one).getByRole('gridcell', { name: '7 11' })).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Close No key' }));
    expect(dataHeaders()).toEqual([written, 'Key', place, 'Body', 'Headers', 'Bytes']);
    expect(screen.getByRole('textbox', { name: 'Filter (SQL WHERE)' })).toBeEnabled();
    expect(screen.getByRole('textbox', { name: 'Filter (SQL WHERE)' })).toHaveAccessibleDescription(
      /key, partition, offset, timestamp, size, body and props/,
    );
    expect(screen.queryByText(/^page 1/)).not.toBeInTheDocument();
    // How many were read, what is left out, and that the order is the page's and not the log's.
    expect(screen.getByText('2 records, committed only')).toBeInTheDocument();
    expect(screen.getByText('In order of time on this page only')).toBeInTheDocument();
  });

  it('order timestamp, then partition, then offset', async () => {
    const rows = [
      record(5, { partition: 1, timestamp: 200, bodyPreview: 'rec-mid' }),
      record(9, { partition: 0, timestamp: 150, bodyPreview: 'rec-second' }),
      record(1, { partition: 1, timestamp: 150, bodyPreview: 'rec-other' }),
      record(3, { partition: 0, timestamp: 150, bodyPreview: 'rec-first' }),
      record(10, { partition: 0, timestamp: 100, bodyPreview: 'rec-early' }),
      record(6, { partition: 1, timestamp: null, bodyPreview: 'rec-none' }),
    ];
    mockKafka(() => page(rows, mergedLog()));
    renderWithProviders(<MessagesView />);
    expect(await listed('rec-early')).toBeInTheDocument();

    const expected = ['rec-early', 'rec-first', 'rec-second', 'rec-other', 'rec-mid', 'rec-none'];
    expect(orderLogRecords(rows).map((row) => row.bodyPreview)).toEqual(expected);
    const rendered = expected.map((body) => list().getByText(body).closest('[role="row"]'));
    for (let i = 1; i < rendered.length; i += 1) {
      expect(rendered[i - 1]!.compareDocumentPosition(rendered[i]!) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    }
  });

  it('a no-timestamp record identified as having none', async () => {
    mockKafka(() =>
      page(
        [
          record(1, { partition: 0, timestamp: null, bodyPreview: 'missing-time' }),
          record(2, { partition: 1, timestamp: 0, bodyPreview: 'zero-time' }),
        ],
        mergedLog(),
      ),
    );
    renderWithProviders(<MessagesView />);

    expect(await listed('missing-time')).toBeInTheDocument();
    expect(list().getByText('zero-time')).toBeInTheDocument();
    expect(list().getAllByText('No timestamp')).toHaveLength(2);
    expect(openRecord().getByText('No timestamp')).toBeInTheDocument();
    expect(screen.queryByText(/1970/)).not.toBeInTheDocument();
    expect(
      orderLogRecords([
        { position: '2', partition: 1, timestamp: 100 },
        { position: '1', partition: 0, timestamp: null },
      ]).map((row) => row.position),
    ).toEqual(['2', '1']);
  });

  it('a focused partition that excludes the other partition', async () => {
    const seen = mockKafka((url) =>
      url.searchParams.get('partition') === '1'
        ? page([record(4, { partition: 1, bodyPreview: 'only-partition-1' })], focusedLog(1))
        : page(
            [
              record(1, { partition: 0, bodyPreview: 'from-partition-0' }),
              record(2, { partition: 1, bodyPreview: 'from-partition-1' }),
            ],
            mergedLog(),
          ),
    );
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);
    expect(await listed('from-partition-0')).toBeInTheDocument();
    expect(list().getByText('from-partition-1')).toBeInTheDocument();

    await user.click(screen.getByRole('combobox', { name: 'Partitions' }));
    await user.click(await screen.findByRole('option', { name: 'One partition' }));
    const field = await screen.findByRole('textbox', { name: 'Partition' });
    await user.clear(field);
    await user.type(field, '1');
    await user.click(screen.getByRole('button', { name: 'Browse' }));

    expect(await listed('only-partition-1')).toBeInTheDocument();
    expect(list().queryByText('from-partition-0')).not.toBeInTheDocument();
    expect(seen.at(-1)!.searchParams.get('partition')).toBe('1');
    expect(screen.getByText('1 record of partition 1, committed only')).toBeInTheDocument();
    expect(openRecord().getByText('Partition 1')).toBeInTheDocument();
  });

  it('starts earliest, latest, offset, and time accepted', async () => {
    const seen = mockKafka(() => page([record(1)], mergedLog()));
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);
    await listed('value-1');
    expect(seen[0].searchParams.get('from')).toBe('earliest');
    expect(seen[0].searchParams.has('partition')).toBe(false);

    await user.click(screen.getByRole('combobox', { name: 'Start from' }));
    // It needs no more words, so it is read at once.
    await user.click(await screen.findByRole('option', { name: 'Latest records' }));
    await waitFor(() => expect(seen.at(-1)!.searchParams.get('from')).toBe('latest'));
    expect(seen.at(-1)!.searchParams.has('partition')).toBe(false);

    await user.click(screen.getByRole('combobox', { name: 'Start from' }));
    await user.click(await screen.findByRole('option', { name: 'From an offset' }));
    const offset = await screen.findByRole('textbox', { name: 'Offset' });
    expect(offset).toHaveAccessibleDescription(/each partition/);
    await user.type(offset, '40');
    await user.click(screen.getByRole('button', { name: 'Browse' }));
    expect(seen.at(-1)!.searchParams.get('from')).toBe('offset');
    expect(seen.at(-1)!.searchParams.get('value')).toBe('40');
    expect(seen.at(-1)!.searchParams.has('partition')).toBe(false);

    await user.click(screen.getByRole('combobox', { name: 'Start from' }));
    await user.click(await screen.findByRole('option', { name: 'From a time' }));
    const time = await screen.findByRole('textbox', { name: 'Time (ISO-8601)' });
    await user.clear(time);
    await user.type(time, '2026-10-28T09:30:00Z');
    await user.click(screen.getByRole('button', { name: 'Browse' }));
    expect(seen.at(-1)!.searchParams.get('from')).toBe('time');
    expect(seen.at(-1)!.searchParams.get('value')).toBe('2026-10-28T09:30:00Z');
    expect(seen.at(-1)!.searchParams.has('partition')).toBe(false);
  });

  it('the URL search restoring all-partitions versus one partition and the start', async () => {
    expect(browseAddress({ from: 'latest' })).toEqual({ from: 'latest' });
    expect(browseAddress({ partition: 'all', from: 'earliest' }).partition).toBeUndefined();
    expect(browseAddress({ partition: null }).partition).toBeUndefined();
    expect(browseAddress({ partition: 3, from: 'time', value: '2026-10-28T09:30:00Z' })).toEqual({
      partition: 3,
      from: 'time',
      value: '2026-10-28T09:30:00Z',
    });
    expect(browseAddress({ at: '0:120,1:40' }).at).toBe('0:120,1:40');
    expect(browseAddress({ at: '0:10:11,1:40' }).at).toBe('0:10:11,1:40');
    expect(browseAddress({ at: '0:12::10' }).at).toBe('0:12::10');
    expect(browseAddress({ at: '0:13:13:10.12,1:6' }).at).toBe('0:13:13:10.12,1:6');
    expect(browseAddress({ at: '120' }).at).toBeUndefined();
    const threeHoles = formatResume([{ partition: 0, offset: 15, pending: '10.12.14' }]);
    const eightSpans = Array.from({ length: 8 }, (_, index) => String(10 + index * 2)).join('.');
    const eightHoles = formatResume([{ partition: 0, offset: 40, pending: eightSpans }]);
    expect(threeHoles).toBe('0:15::10.12.14');
    expect(eightSpans.split('.')).toHaveLength(8);
    expect(eightHoles).toBe(`0:40::${eightSpans}`);
    expect(browseAddress({ at: threeHoles }).at).toBe(threeHoles);
    expect(browseAddress({ at: eightHoles }).at).toBe(eightHoles);
    expect(browseOf({ at: threeHoles }).at).toBe(threeHoles);
    expect(browseOf({ at: eightHoles }).at).toBe(eightHoles);
    expect(
      formatResume([
        { partition: 1, offset: 6 },
        { partition: 0, offset: 10, end: 11 },
      ]),
    ).toBe('0:10:11,1:6');
    expect(
      formatResume([
        { partition: 0, offset: 12, pending: '10' },
        { partition: 1, offset: 6 },
      ]),
    ).toBe('0:12::10,1:6');
    expect(formatResume([{ partition: 0, offset: 13, end: 13, pending: '10.12' }])).toBe('0:13:13:10.12');

    searchState = { from: 'latest' };
    const seen = mockKafka(() => page([record(1)], mergedLog()));
    renderWithProviders(<MessagesView />);
    await listed('value-1');
    expect(seen[0].searchParams.get('from')).toBe('latest');
    expect(seen[0].searchParams.has('partition')).toBe(false);

    cleanup();
    searchState = { partition: 2, from: 'offset', value: '9' };
    const focused = mockKafka(() => page([record(9, { partition: 2 })], focusedLog(2, { end: 20 })));
    renderWithProviders(<MessagesView />);
    await listed('value-9');
    expect(focused[0].searchParams.get('partition')).toBe('2');
    expect(focused[0].searchParams.get('from')).toBe('offset');
    expect(focused[0].searchParams.get('value')).toBe('9');
  });

  it('opens a merged row from its menu with that row’s partition, including partition 0', async () => {
    const detailUrls: URL[] = [];
    const seen = mockKafka(() =>
      page(
        [
          record(40, { partition: 0, bodyPreview: 'on-partition-0' }),
          record(41, { partition: 3, bodyPreview: 'on-partition-3' }),
        ],
        mergedLog(),
      ),
    );
    server.use(
      http.get('*/api/v1/clusters/k1/resources/:kind/:name/messages/:position', ({ request, params }) => {
        detailUrls.push(new URL(request.url));
        return HttpResponse.json({
          position: String(params.position),
          type: 0,
          durable: true,
          priority: 0,
          timestamp: 1,
          expiration: 0,
          size: 1,
          body: 'opened',
          bodyEncoding: 'TEXT',
          bodyTruncated: false,
          stringProperties: {},
          intProperties: {},
          longProperties: {},
          doubleProperties: {},
          booleanProperties: {},
          redactions: [],
          withheld: [],
          tombstone: false,
        });
      }),
    );
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);
    await listed('on-partition-0');
    expect(seen[0].searchParams.has('partition')).toBe(false);

    await user.click(await list().findByRole('button', { name: 'Actions for message 40' }));
    const menu = await screen.findByRole('menu', { name: 'Actions for message 40' });
    await user.click(within(menu).getByRole('menuitem', { name: 'Copy link to this message' }));
    expect(await navigator.clipboard.readText()).toContain('messagePartition=0');

    await user.click(await screen.findByRole('button', { name: 'Actions for message 40' }));
    const again = await screen.findByRole('menu', { name: 'Actions for message 40' });
    const open = within(again).getByRole('menuitem', { name: 'Open details' });
    expect(open).toHaveAttribute('href', expect.stringContaining('messagePartition=0'));
    await user.click(open);

    await waitFor(() => expect(detailUrls.length).toBeGreaterThan(0));
    expect(detailUrls.at(-1)!.pathname.endsWith('/40')).toBe(true);
    expect(detailUrls.at(-1)!.searchParams.get('partition')).toBe('0');
  });

  it('a stream browse still on its single log', () => {
    const stream = messageQuery(true, true, { partition: null, from: 'earliest' }, {}, 1, 200);
    expect(stream).toEqual({ partition: 0, from: 'earliest', value: undefined, at: undefined, size: 200 });
    const merged = messageQuery(true, false, { partition: null, from: 'earliest', at: '0:120,1:40' }, {}, 1, 200);
    expect(merged.partition).toBeUndefined();
    expect(merged.at).toBe('0:120,1:40');
    expect(merged.size).toBe(200);
    const one = messageQuery(true, false, { partition: 4, from: 'latest' }, {}, 1, 200);
    expect(one.partition).toBe(4);
    expect(one.at).toBeUndefined();
  });

  it('browses from an offset, checking the value beside its field first', async () => {
    const seen = mockKafka(() => page([record(500, { partition: 3 })], focusedLog(3)));
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);
    await listed('value-500');

    await user.click(screen.getByRole('combobox', { name: 'Partitions' }));
    await user.click(await screen.findByRole('option', { name: 'One partition' }));
    const field = await screen.findByRole('textbox', { name: 'Partition' });
    await user.clear(field);
    await user.type(field, '3');
    await user.click(screen.getByRole('combobox', { name: 'Start from' }));
    await user.click(await screen.findByRole('option', { name: 'From an offset' }));
    await user.click(screen.getByRole('button', { name: 'Browse' }));
    expect(await screen.findByText('Enter the offset as a whole number, such as 120.')).toBeInTheDocument();

    await user.type(screen.getByRole('textbox', { name: 'Offset' }), '500');
    await user.click(screen.getByRole('button', { name: 'Browse' }));
    await listed('value-500');
    const last = seen.at(-1)!;
    expect(last.searchParams.get('partition')).toBe('3');
    expect(last.searchParams.get('from')).toBe('offset');
    expect(last.searchParams.get('value')).toBe('500');
  });

  it('states the end of the log when the offset is past it, and that retention moved the start', async () => {
    searchState = { partition: 0, from: 'offset', value: '5000' };
    mockKafka(() =>
      page([], { partition: 0, start: 200, end: 900, next: null, retentionMoved: true, uncommittedHidden: true }),
    );
    renderWithProviders(<MessagesView />);

    expect(await screen.findByText('That offset is past the end of the partition')).toBeInTheDocument();
    expect(screen.getByText(/The log ends at offset 900/)).toBeInTheDocument();
    expect(screen.getByText('Retention removed the start of the partition')).toBeInTheDocument();
    expect(await screen.findByText('No records from here')).toBeInTheDocument();
  });

  it('says an offset past every partition is not one shared end', async () => {
    searchState = { from: 'offset', value: '50' };
    mockKafka(() => ({
      ...page([], mergedLog()),
      notice: 'Offset 50 is past the end of every partition. Each partition ends at its own offset.',
    }));
    renderWithProviders(<MessagesView />);

    expect(await screen.findByText(/past the end of every partition/)).toBeInTheDocument();
    expect(screen.queryByText('That offset is past the end of the partition')).not.toBeInTheDocument();
    expect(await screen.findByText(/No partition has a committed record/)).toBeInTheDocument();
  });

  it("says where the group stands on the partition when it is read through the group's subscription", async () => {
    searchState = { partition: 0 };
    mockKafka(() =>
      page([record(0)], {
        partition: 0,
        start: 0,
        end: 900,
        next: null,
        retentionMoved: false,
        uncommittedHidden: true,
        subscriptionPosition: 640,
      }),
    );
    renderWithProviders(<MessagesView />);

    expect(await screen.findByText(/The consumer group has read partition 0 up to offset 640/)).toBeInTheDocument();
  });

  it('says the group position is unavailable when the read did not report one', async () => {
    searchState = { partition: 0 };
    mockKafka(() =>
      page([record(0)], {
        partition: 0,
        start: 0,
        end: 900,
        next: null,
        retentionMoved: false,
        uncommittedHidden: true,
        subscriptionPosition: null,
      }),
    );
    renderWithProviders(<MessagesView />);

    expect(
      await screen.findByText(/How far the consumer group has read this partition is unavailable/),
    ).toBeInTheDocument();
    expect(screen.queryByText(/undefined/)).toBeNull();
    expect(screen.queryByText(/stands at offset 0/)).toBeNull();
  });

  it('leaves out move and delete by selector, which the system cannot do', async () => {
    mockKafka(() =>
      page([record(0)], { partition: 0, start: 0, end: 1, next: null, retentionMoved: false, uncommittedHidden: true }),
    );
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);
    await listed('value-0');

    await user.click(screen.getByRole('button', { name: 'Actions' }));
    expect(await screen.findByRole('menuitem', { name: /^Purge subscription/ })).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('menuitem', { name: /by selector/ })).not.toBeInTheDocument());
  });

  it('offers the next records from the offset the focused partition ends at, and shows the record key', async () => {
    searchState = { partition: 0 };
    const seen = mockKafka((url) =>
      url.searchParams.get('value') === '2'
        ? page([record(2)], focusedLog(0, { end: 3 }))
        : page([{ ...record(0), key: 'order-17' }, record(1)], focusedLog(0, { end: 3, next: 2 })),
    );
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);

    expect(await listed('order-17')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Next records in partition 0, from offset 2' }));
    expect(await listed('value-2')).toBeInTheDocument();
    const last = seen.at(-1)!;
    expect(last.searchParams.get('partition')).toBe('0');
    expect(last.searchParams.get('from')).toBe('offset');
    expect(last.searchParams.get('value')).toBe('2');
    expect(last.searchParams.has('at')).toBe(false);
    expect(screen.queryByRole('button', { name: /Next records/ })).not.toBeInTheDocument();
  });

  it('continues a merged page from each partition, not from one offset', async () => {
    const seen = mockKafka((url) =>
      url.searchParams.has('at')
        ? page([record(11, { partition: 0, bodyPreview: 'continued' })], mergedLog())
        : page(
            [record(10, { partition: 0, bodyPreview: 'kept-0' }), record(5, { partition: 1, bodyPreview: 'kept-1' })],
            mergedLog({
              resume: [
                { partition: 1, offset: 6 },
                { partition: 0, offset: 11 },
              ],
            }),
          ),
    );
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);

    expect(await listed('kept-0')).toBeInTheDocument();
    await user.click(
      screen.getByRole('button', { name: 'Next records, continuing each partition from its own offset' }),
    );
    expect(await listed('continued')).toBeInTheDocument();
    const last = seen.at(-1)!;
    expect(last.searchParams.get('at')).toBe('0:11,1:6');
    expect(last.searchParams.has('partition')).toBe(false);
    expect(last.searchParams.has('value')).toBe(false);
    expect(last.searchParams.get('size')).toBe('200');
  });

  it('sends back every owed offset when the server names more than two', async () => {
    const pending = '10.12.14';
    const seen = mockKafka((url) =>
      url.searchParams.has('at')
        ? page([record(10, { partition: 0, bodyPreview: 'owed-10' })], mergedLog())
        : page(
            [
              record(11, { partition: 0, bodyPreview: 'shown-11' }),
              record(13, { partition: 0, bodyPreview: 'shown-13' }),
            ],
            mergedLog({ resume: [{ partition: 0, offset: 15, pending }] }),
          ),
    );
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);

    expect(await listed('shown-11')).toBeInTheDocument();
    await user.click(
      screen.getByRole('button', { name: 'Next records, continuing each partition from its own offset' }),
    );
    expect(await listed('owed-10')).toBeInTheDocument();
    expect(seen.at(-1)!.searchParams.get('at')).toBe(`0:15::${pending}`);
    expect(seen.at(-1)!.searchParams.has('partition')).toBe(false);
    expect(seen.at(-1)!.searchParams.has('value')).toBe(false);
  });

  it('purges a log by moving its position, and keeps the reason in the dialog when the run is refused', async () => {
    mockKafka(() =>
      page([record(0)], { partition: 0, start: 0, end: 1, next: null, retentionMoved: false, uncommittedHidden: true }),
    );
    const calls: boolean[] = [];
    server.use(
      http.post('*/api/v1/clusters/k1/resources/kafka.group-topic/orders\\:purge', ({ request }) => {
        const dryRun = new URL(request.url).searchParams.get('dryRun') === 'true';
        calls.push(dryRun);
        return dryRun
          ? HttpResponse.json({ affectedCount: 0, skippedCount: 1200, cap: 100000, overCap: false, dryRun: true })
          : HttpResponse.json(
              { title: 'Failed precondition', detail: 'The group began rebalancing. Try again when it is stable.' },
              { status: 409 },
            );
      }),
    );
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);
    await user.click(await screen.findByRole('button', { name: 'Actions' }));
    await user.click(await screen.findByRole('menuitem', { name: /^Purge subscription/ }));

    const dialog = await screen.findByRole('dialog', { name: 'Skip the records of orders' });
    expect(await within(dialog).findByText(/moves orders to the end of its log/)).toBeInTheDocument();
    expect(within(dialog).getByText(/No record is deleted/)).toBeInTheDocument();
    await holdButton(within(dialog).getByRole('button', { name: 'Skip 1,200 records' }));

    expect(await within(dialog).findByText('The system refuses this purge right now')).toBeInTheDocument();
    expect(within(dialog).getAllByText(/began rebalancing/).length).toBeGreaterThan(0);
    expect(screen.getByRole('dialog')).toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: 'Skip 1,200 records' })).toBeDisabled();
    expect(calls).toEqual([true, false]);
  });

  it('claims the newest records only for the first page read from the end', async () => {
    searchState = { from: 'latest' };
    const resume = [{ partition: 0, offset: 3, end: 10 }];
    mockKafka((url) =>
      url.searchParams.has('at')
        ? page([record(3)], mergedLog())
        : page([record(10, { timestamp: 100 }), record(11, { timestamp: 200 })], mergedLog({ resume })),
    );
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);
    expect(await screen.findByText('2 newest records, committed only')).toBeInTheDocument();
    // Newest first.
    const [, newest, older] = list().getAllByRole('row');
    expect(newest).toHaveTextContent('value-11');
    expect(older).toHaveTextContent('value-10');

    await user.click(
      screen.getByRole('button', { name: 'More records, continuing each partition from its own offset' }),
    );
    expect(await screen.findByText('1 record, committed only')).toBeInTheDocument();
    // The end has been read; what is older than it is one step away.
    await user.click(screen.getByRole('button', { name: 'Read from the earliest record' }));
    expect(searchState).toMatchObject({ from: undefined, at: undefined });
  });

  it('does not claim the newest records when the page was cut short or filtered', async () => {
    searchState = { from: 'latest' };
    mockKafka(() => ({ ...page([record(10)], mergedLog()), truncated: true }));
    renderWithProviders(<MessagesView />);
    expect(await screen.findByText('1 record, committed only')).toBeInTheDocument();
    expect(screen.getByText('Cut short: the page reached its size limit')).toBeInTheDocument();
    cleanup();

    searchState = { from: 'latest', filter: 'size > 1' };
    mockKafka(() => page([record(10)], mergedLog()));
    renderWithProviders(<MessagesView />);
    expect(await screen.findByText('1 matching record, committed only')).toBeInTheDocument();
  });

  it('goes back from the latest records of a partition to the ones before them', async () => {
    searchState = { partition: 2, from: 'latest' };
    const seen = mockKafka(() => page([record(700, { partition: 2 })], focusedLog(2)));
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);
    await listed('value-700');
    await user.click(screen.getByRole('button', { name: 'Earlier records in partition 2, from offset 500' }));
    await waitFor(() => expect(seen.at(-1)!.searchParams.get('value')).toBe('500'));
    // The controls say where the page now starts.
    expect(screen.getByRole('textbox', { name: 'Offset' })).toHaveValue('500');
  });

  it('keeps the open record and a closed pane in the address, and says when the list no longer holds the record', async () => {
    mockKafka(() => page([record(10), record(11, { partition: 3 })], mergedLog()));
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);
    await listed('value-11');
    // Offered by the page, so the address does not name it.
    expect(openRecord().getByText('Offset 10')).toBeInTheDocument();
    expect(searchState.record).toBeUndefined();

    await user.click(list().getByText('value-11'));
    expect(searchState).toMatchObject({ record: '3:11' });
    expect(openRecord().getByText('Offset 11')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Close No key' }));
    expect(searchState).toMatchObject({ record: undefined, pane: 'closed' });
    expect(screen.queryByRole('region', { name: 'The open record' })).not.toBeInTheDocument();
    expect(screen.getByRole('grid', { name: 'Messages' })).toContainElement(document.activeElement as HTMLElement);

    // As the back button does it.
    act(() => {
      searchState = { record: '3:99' };
      searchListeners.forEach((listener) => listener());
    });
    expect(openRecord().getByRole('heading', { name: 'Partition 3, offset 99' })).toBeInTheDocument();
    expect(openRecord().getByText('Not in this list')).toBeInTheDocument();
    await user.click(openRecord().getByRole('button', { name: 'Details' }));
    expect(searchState).toMatchObject({ message: '99', messagePartition: 3 });
  });

  it('follows the address when it changes under the filter', async () => {
    searchState = { filter: 'size > 1' };
    mockKafka(() => page([record(10)], mergedLog()));
    renderWithProviders(<MessagesView />);
    await listed('value-10');
    act(() => {
      searchState = { filter: 'size > 9' };
      searchListeners.forEach((listener) => listener());
    });
    expect(screen.getByRole('textbox', { name: 'Filter (SQL WHERE)' })).toHaveValue('size > 9');
    await act(() => new Promise((resolve) => setTimeout(resolve, 300)));
    expect(searchState).toEqual({ filter: 'size > 9' });
  });

  it('says a body the list holds only the start of, and keeps a masked value masked in the row, the pane and the file', async () => {
    const start = '{"status":"paid","card":"[redacted card number]","note":"';
    const masked = {
      location: 'BODY',
      path: '$.card',
      dataClass: 'PAN',
      label: 'card number',
      action: 'REDACT',
      clear: false,
    };
    const row = record(10, {
      size: 900,
      bodyPreview: start.padEnd(200, 'x'),
      bodyTruncated: true,
      redactions: [masked],
      headers: [{ name: 'token', value: '[redacted secret]', encoding: 'TEXT', masked: true }],
      headerCount: 1,
    });
    mockKafka(() => page([row], mergedLog()));
    server.use(
      http.get('*/api/v1/clusters/k1/resources/:kind/:name/messages/:position', () =>
        HttpResponse.json({ title: 'Gone', detail: 'The record was removed.' }, { status: 404 }),
      ),
    );
    const spy = vi.spyOn(downloads, 'download').mockImplementation(() => {});
    const user = userEvent.setup();
    renderWithProviders(<MessagesView />);
    await listed('[redacted card number]');
    // The list has 200 characters of 900: the fields it counts are at least so many.
    expect(list().getByRole('columnheader', { name: 'card' })).toBeInTheDocument();
    expect(list().getByText(/^x+…$/)).toBeInTheDocument();
    expect(openRecord().getByText('first 200 of 900 bytes')).toBeInTheDocument();
    expect(openRecord().getByText('Masked')).toBeInTheDocument();
    expect(openRecord().getByText('Masked: card number')).toBeInTheDocument();
    expect(await openRecord().findByText(/The record was removed/)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Actions' }));
    await user.click(await screen.findByRole('menuitem', { name: 'JSON' }));
    expect(String(spy.mock.calls[0][1])).toContain('[redacted card number]');
    expect(String(spy.mock.calls[0][1])).toContain('[redacted secret]');
    spy.mockRestore();
  });
});
