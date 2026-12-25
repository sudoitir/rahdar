import { describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { holding } from '../../test/access.ts';
import { holdButton } from '../../test/hold.ts';
import { mockKafkaCluster } from '../../test/kafkaCluster.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { ledger } from '../../test/features.ts';
import { KAFKA_KINDS, KAFKA_SYSTEM } from '../../test/wire.ts';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { notify } from '../../ui/notify.ts';

const BASE = '*/api/v1/clusters/k1/kafka/connect/connectors/orders-sink';
const DETAIL = {
  name: 'orders-sink',
  type: 'sink',
  plugin: 'io.example.JdbcSink',
  state: 'failed',
  worker: 'w1:8083',
  tasksTotal: 2,
  tasksRunning: 1,
  tasksFailed: 1,
  error: 'ConnectException: db is down',
  trace: 'ConnectException: db is down\n\tat the.long.Trace',
  traceTruncated: true,
  tasks: [
    { id: 0, state: 'running', worker: 'w1:8083', trace: null },
    { id: 1, state: 'failed', worker: 'w2:8083', trace: 'Task blew up\n\tat task.Trace' },
  ],
  config: [
    { key: 'name', value: 'orders-sink', masked: false, reference: false },
    { key: 'connector.class', value: 'io.example.JdbcSink', masked: false, reference: false },
    { key: 'topics', value: 'orders', masked: false, reference: false },
    { key: 'connection.password', value: null, masked: true, reference: false },
    { key: 'connection.user', value: '${file:/etc/db:user}', masked: false, reference: true },
  ],
  topics: ['orders'],
  topicsNote: null,
};

const PREVIEW = {
  action: 'pause',
  connector: 'orders-sink',
  changes: [],
  errors: [],
  valid: true,
  tasks: [],
  topics: [],
  words: ["Stops processing on orders-sink's 2 tasks; they keep their resources."],
  destructive: false,
  etag: 'n1',
};

function serve(permissions?: string[], handlers: Parameters<typeof server.use> = [], detail: object = DETAIL) {
  mockKafkaCluster(permissions);
  server.use(
    ...(permissions ? [holding(...permissions)] : []),
    http.get(BASE, () => HttpResponse.json(detail)),
    http.get('*/api/v1/clusters/k1/kafka/connect/connectors', () =>
      HttpResponse.json({ reachable: true, reason: null, lastSeenAt: null, data: [], truncated: false, shown: 0 }),
    ),
    ...handlers,
  );
}

type Call = { path: string; body: Record<string, unknown> };
function record(calls: Call[], preview: object = PREVIEW) {
  return [
    http.post(`${BASE}\\:preview`, async ({ request }) => {
      calls.push({ path: 'preview', body: (await request.json()) as never });
      return HttpResponse.json(preview);
    }),
    http.post(`${BASE}\\:apply`, async ({ request }) => {
      calls.push({ path: 'apply', body: (await request.json()) as never });
      return HttpResponse.json({});
    }),
    http.post(`${BASE}/config\\:preview`, async ({ request }) => {
      calls.push({ path: 'preview', body: (await request.json()) as never });
      return HttpResponse.json(preview);
    }),
    http.post(`${BASE}/config\\:apply`, async ({ request }) => {
      calls.push({ path: 'apply', body: (await request.json()) as never });
      return HttpResponse.json({});
    }),
  ];
}

describe('one connector', () => {
  it('shows the error in words with the traces, the tasks, and settings with secrets hidden', async () => {
    serve();
    renderAppAt('/clusters/k1/kafka/connect/orders-sink');
    expect(await screen.findByText('orders-sink has failed')).toBeInTheDocument();
    // The traces sit behind a disclosure until asked for.
    const user = userEvent.setup();
    await user.click(screen.getByRole('button', { name: 'Show trace of the connector' }));
    await user.click(screen.getByRole('button', { name: 'Show trace of task 1' }));
    expect(screen.getByLabelText('Trace of the connector')).toHaveTextContent('the.long.Trace');
    expect(screen.getByText(/The trace is cut/)).toBeInTheDocument();
    expect(screen.getByLabelText('Trace of task 1')).toHaveTextContent('task.Trace');
    const settings = screen.getByRole('table', { name: 'Settings' });
    expect(within(settings).getByText('Hidden (set)')).toBeInTheDocument();
    expect(within(settings).getByText(/\(reference\)/)).toBeInTheDocument();
    expect(within(screen.getByRole('table', { name: 'Tasks' })).getAllByText('Failed').length).toBeGreaterThan(0);
  });

  it('states a failure to read it', async () => {
    mockKafkaCluster();
    server.use(
      http.get(BASE, () =>
        HttpResponse.json(
          { type: 'about:blank', title: 'Not found', status: 404, detail: 'No connector orders-sink.' },
          { status: 404 },
        ),
      ),
    );
    renderAppAt('/clusters/k1/kafka/connect/orders-sink');
    expect(await screen.findByText(/No connector orders-sink/)).toBeInTheDocument();
  });

  it('keeps the actions visible and disabled for a reader', async () => {
    serve(['connector:read']);
    renderAppAt('/clusters/k1/kafka/connect/orders-sink');
    await screen.findByRole('button', { name: 'Pause' });
    await waitFor(() => expect(screen.getByRole('button', { name: 'Pause' })).toBeDisabled());
    expect(screen.getByRole('button', { name: 'Delete' })).toBeDisabled();
  });

  it('reviews a pause, then applies it after a hold with the etag', async () => {
    const calls: Call[] = [];
    serve(undefined, record(calls));
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/connect/orders-sink');
    await user.click(await screen.findByRole('button', { name: 'Pause' }));
    const dialog = await screen.findByRole('dialog', { name: 'Pause connector orders-sink' });
    expect(await within(dialog).findByText(/Stops processing on orders-sink/)).toBeInTheDocument();
    const apply = within(dialog).getByRole('button', { name: 'Pause connector orders-sink' });
    await user.click(apply);
    expect(calls.map((c) => c.path)).toEqual(['preview']);
    await holdButton(apply);
    await waitFor(() => expect(calls.map((c) => c.path)).toEqual(['preview', 'apply']));
    expect(calls[0].body).toMatchObject({ action: 'pause' });
    expect(calls[1].body).toMatchObject({ action: 'pause', etag: 'n1' });
  });

  it('restarts only the failed tasks when asked to', async () => {
    const calls: Call[] = [];
    serve(
      undefined,
      record(calls, {
        ...PREVIEW,
        action: 'restart',
        destructive: true,
        words: ['Restarts orders-sink and its 1 failed task.'],
      }),
    );
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/connect/orders-sink');
    await user.click(await screen.findByRole('button', { name: 'Restart failed tasks' }));
    await screen.findByRole('dialog', { name: 'Restart the failed tasks of orders-sink' });
    await waitFor(() => expect(calls).toHaveLength(1));
    expect(calls[0].body).toMatchObject({ action: 'restart', onlyFailed: true });
  });

  it('says so when a restart leaves a task failed, instead of reporting it done', async () => {
    const partial = vi.spyOn(notify, 'partial');
    const succeeded = vi.spyOn(notify, 'succeeded');
    serve(undefined, [
      http.post(`${BASE}\\:apply`, () =>
        HttpResponse.json({
          action: 'restart',
          connector: 'orders-sink',
          outcome: 'partial',
          notes: ['Task 0 is still failed.'],
          result: {
            name: 'orders-sink',
            tasks: [
              { id: 0, state: 'running', worker: 'w:8083', trace: null },
              { id: 1, state: 'failed', worker: 'w:8083', trace: 'boom' },
            ],
          },
        }),
      ),
      ...record([]),
    ]);
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/connect/orders-sink');
    await user.click(await screen.findByRole('button', { name: 'Restart' }));
    const dialog = await screen.findByRole('dialog', { name: 'Restart connector orders-sink' });
    await within(dialog).findByText(/Stops processing on orders-sink/);
    await holdButton(within(dialog).getByRole('button', { name: 'Restart connector orders-sink' }));
    // The page carries the outcome, per task; a toast would repeat it.
    expect(partial).not.toHaveBeenCalled();
    expect(succeeded).not.toHaveBeenCalled();
    // The page says what is still failed, read from the connector as the page has it, one line a task.
    expect(await screen.findByText('Restarted 1 of 2 tasks')).toBeInTheDocument();
    expect(screen.getByText(/^Task 1:/)).toBeInTheDocument();
  });

  it('sends only what changed when settings are edited, and never a secret that was not retyped', async () => {
    const calls: Call[] = [];
    serve(
      undefined,
      record(calls, {
        ...PREVIEW,
        action: 'update',
        changes: [
          { key: 'topics', before: 'orders', after: 'orders,returns', masked: false, change: 'changed' },
          { key: 'connection.password', before: null, after: null, masked: true, change: 'unchanged' },
        ],
        words: ['Restarts the tasks with the new settings.'],
        destructive: true,
      }),
    );
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/connect/orders-sink');
    await user.click(await screen.findByRole('button', { name: 'Edit settings' }));
    const form = await screen.findByRole('dialog', { name: 'Edit the settings of orders-sink' });
    const topics = within(form).getByLabelText('Value of topics');
    await user.clear(topics);
    await user.type(topics, 'orders,returns');
    expect(within(form).getByLabelText('Value of connection.password')).toHaveValue('');
    await user.click(within(form).getByRole('button', { name: 'Review change' }));

    const dialog = await screen.findByRole('dialog', { name: 'Change the settings of orders-sink' });
    expect(await within(dialog).findByText('Hidden (unchanged)')).toBeInTheDocument();
    await holdButton(within(dialog).getByRole('button', { name: 'Change the settings of orders-sink' }));
    await waitFor(() => expect(calls.map((c) => c.path)).toEqual(['preview', 'apply']));
    expect(calls[0].body).toEqual({ set: { topics: 'orders,returns' }, remove: [] });
    expect(calls[1].body).toMatchObject({ etag: 'n1' });
  });

  it('shows a setting without the password in it, and keeps it unless a whole new value is typed', async () => {
    const calls: Call[] = [];
    const url = 'jdbc:postgresql://db/a?password=[redacted]';
    serve(
      undefined,
      record(calls, {
        ...PREVIEW,
        action: 'update',
        changes: [
          { key: 'connection.url', before: url, after: 'a new value, not shown', masked: true, change: 'changed' },
        ],
      }),
      { ...DETAIL, config: [...DETAIL.config, { key: 'connection.url', value: url, masked: true, reference: false }] },
    );
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/connect/orders-sink');
    expect(within(await screen.findByRole('table', { name: 'Settings' })).getByText(url)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Edit settings' }));
    const form = await screen.findByRole('dialog', { name: 'Edit the settings of orders-sink' });
    const field = within(form).getByLabelText('Value of connection.url');
    expect(field).toHaveValue('');
    expect(field).toHaveAccessibleDescription(/Now: jdbc:postgresql:\/\/db\/a\?password=\[redacted\]$/);
    await user.click(within(form).getByRole('button', { name: 'Review change' }));
    expect(calls).toEqual([]);
    expect(within(form).getByRole('alert')).toHaveTextContent('Nothing has changed yet');
    await user.type(field, 'jdbc:postgresql://other/a');
    await user.click(within(form).getByRole('button', { name: 'Review change' }));

    const dialog = await screen.findByRole('dialog', { name: 'Change the settings of orders-sink' });
    expect(await within(dialog).findByText(url)).toBeInTheDocument();
    expect(within(dialog).getByText('a new value, not shown')).toBeInTheDocument();
    expect(calls[0].body).toEqual({ set: { 'connection.url': 'jdbc:postgresql://other/a' }, remove: [] });
  });

  it('holds a delete as a destructive action and leaves for the list when it ran', async () => {
    const calls: Call[] = [];
    serve(
      undefined,
      record(calls, {
        ...PREVIEW,
        action: 'delete',
        destructive: true,
        words: ['Stops orders-sink and removes its settings.'],
      }),
    );
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/connect/orders-sink');
    await user.click(await screen.findByRole('button', { name: 'Delete' }));
    const dialog = await screen.findByRole('dialog', { name: 'Delete connector orders-sink' });
    await within(dialog).findByText(/removes its settings/);
    await holdButton(within(dialog).getByRole('button', { name: 'Delete connector orders-sink' }));
    expect(await screen.findByText('No connectors')).toBeInTheDocument();
  });

  it('asks for a new review when the connector changed since the review', async () => {
    serve(undefined, [
      http.post(`${BASE}\\:preview`, () => HttpResponse.json(PREVIEW)),
      http.post(`${BASE}\\:apply`, () =>
        HttpResponse.json({ type: 'about:blank', title: 'Stale', status: 412 }, { status: 412 }),
      ),
    ]);
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/connect/orders-sink');
    await user.click(await screen.findByRole('button', { name: 'Pause' }));
    const dialog = await screen.findByRole('dialog', { name: 'Pause connector orders-sink' });
    await within(dialog).findByText(/Stops processing/);
    await holdButton(within(dialog).getByRole('button', { name: 'Pause connector orders-sink' }));
    expect(await within(dialog).findByRole('button', { name: 'Review again' })).toBeInTheDocument();
  });

  it('says a connector change was sent for approval when the cluster holds it', async () => {
    const held = vi.spyOn(notify, 'held');
    serve(undefined, [
      http.post(`${BASE}\\:preview`, () => HttpResponse.json(PREVIEW)),
      http.post(`${BASE}\\:apply`, () =>
        HttpResponse.json(
          { heldOperation: { summary: 'Pause connector orders-sink', expiresAt: '', link: '' } },
          { status: 202, headers: { 'X-Rahdar-Held-Operation': 'h-1' } },
        ),
      ),
    ]);
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/connect/orders-sink');
    await user.click(await screen.findByRole('button', { name: 'Pause' }));
    const dialog = await screen.findByRole('dialog', { name: 'Pause connector orders-sink' });
    await within(dialog).findByText(/Stops processing/);
    await holdButton(within(dialog).getByRole('button', { name: 'Pause connector orders-sink' }));
    await waitFor(() => expect(held).toHaveBeenCalledWith(expect.objectContaining({ id: 'h-1' })));
  });

  it('offers no actions on a cluster that cannot change connectors', async () => {
    serve();
    server.use(
      http.get('*/api/v1/clusters/k1', () =>
        HttpResponse.json({
          id: 'k1',
          name: 'events',
          description: null,
          system: KAFKA_SYSTEM,
          kinds: KAFKA_KINDS,
          views: [],
          topology: { clusterId: 'k1', nodes: [] },
          features: ledger({ [FEATURE.kafkaConnectorsManage]: 'UNAVAILABLE' }, {}, 'kafka'),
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
    );
    renderAppAt('/clusters/k1/kafka/connect/orders-sink');
    await screen.findByText('orders-sink has failed');
    await waitFor(() => expect(screen.queryByRole('button', { name: 'Pause' })).not.toBeInTheDocument());
    expect(screen.queryByRole('button', { name: 'Delete' })).not.toBeInTheDocument();
  });

  it('names the topics from the settings when the worker reports none', async () => {
    serve(undefined, [], { ...DETAIL, topics: [] });
    renderAppAt('/clusters/k1/kafka/connect/orders-sink');
    expect(await screen.findByText(/From the connector settings/)).toBeInTheDocument();
  });

  it('calls a restart that brings no task back a failure, not a part', async () => {
    const failed = vi.spyOn(notify, 'failed');
    const partial = vi.spyOn(notify, 'partial');
    serve(undefined, [
      http.post(`${BASE}\\:apply`, () =>
        HttpResponse.json({
          action: 'restart',
          connector: 'orders-sink',
          outcome: 'partial',
          notes: ['Task 0 is still failed.'],
          result: { name: 'orders-sink', tasks: [{ id: 0, state: 'failed', worker: 'w:8083', trace: 'boom' }] },
        }),
      ),
      ...record([]),
    ]);
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/connect/orders-sink');
    await user.click(await screen.findByRole('button', { name: 'Restart' }));
    const dialog = await screen.findByRole('dialog', { name: 'Restart connector orders-sink' });
    await within(dialog).findByText(/Stops processing on orders-sink/);
    await holdButton(within(dialog).getByRole('button', { name: 'Restart connector orders-sink' }));
    // The page says what is not running, and no toast repeats it.
    expect(await screen.findByText('Restarted 1 of 2 tasks')).toBeInTheDocument();
    expect(failed).not.toHaveBeenCalled();
    expect(partial).not.toHaveBeenCalled();
  });
});
