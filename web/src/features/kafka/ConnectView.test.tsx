import { describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { paged } from '../../kernel/api/paging.ts';
import { holding } from '../../test/access.ts';
import { holdButton } from '../../test/hold.ts';
import { mockKafkaCluster } from '../../test/kafkaCluster.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';

const FAILED = {
  name: 'orders-sink',
  type: 'sink',
  plugin: 'io.example.JdbcSink',
  state: 'FAILED',
  worker: 'w1:8083',
  tasksTotal: 2,
  tasksRunning: 1,
  tasksFailed: 1,
  error: 'org.apache.kafka.connect.errors.ConnectException: db is down\n\tat x',
};
const OK = {
  ...FAILED,
  name: 'audit-source',
  type: 'SOURCE',
  state: 'RUNNING',
  tasksFailed: 0,
  tasksRunning: 2,
  error: null,
};
const BASE = '*/api/v1/clusters/k1/kafka/connect';

const list = (over: object = {}) => ({
  reachable: true,
  reason: null,
  lastSeenAt: null,
  data: [FAILED, OK],
  truncated: false,
  shown: 2,
  ...over,
});

function serve(body: object, permissions?: string[], handlers: Parameters<typeof server.use> = []) {
  mockKafkaCluster(permissions);
  server.use(
    ...(permissions ? [holding(...permissions)] : []),
    http.get(`${BASE}/connectors`, () => HttpResponse.json(body)),
    ...handlers,
  );
}

describe('the connectors', () => {
  it('lists them with the state in words and the error of a failed one', async () => {
    serve(list());
    renderAppAt('/clusters/k1/kafka/connect');
    const grid = await screen.findByRole('grid', { name: 'Connectors' });
    expect(await within(grid).findByText('orders-sink')).toBeInTheDocument();
    expect(within(grid).getByText('Failed')).toBeInTheDocument();
    expect(within(grid).getByText('Running')).toBeInTheDocument();
    expect(within(grid).getByText(/db is down/)).toBeInTheDocument();
    expect(within(grid).getByText('1 of 2 running, 1 failed')).toBeInTheDocument();
  });

  it('says the Connect cluster is unreachable, with the reason and when it last answered', async () => {
    serve(
      list({
        reachable: false,
        reason: 'Connection refused.',
        lastSeenAt: '2026-12-01T10:00:00Z',
        data: [],
        shown: 0,
      }),
    );
    renderAppAt('/clusters/k1/kafka/connect');
    expect(await screen.findByText('The Connect cluster is not reachable')).toBeInTheDocument();
    expect(screen.getByText(/Connection refused\./)).toBeInTheDocument();
    expect(screen.getByText(/It last answered on/)).toBeInTheDocument();
    expect(screen.queryByRole('grid', { name: 'Connectors' })).not.toBeInTheDocument();
  });

  it('says so when it has never been reached, never leaving the time blank', async () => {
    serve(list({ reachable: false, reason: null, lastSeenAt: null, data: [], shown: 0 }));
    renderAppAt('/clusters/k1/kafka/connect');
    expect(await screen.findByText(/has not had an answer from it yet/)).toBeInTheDocument();
  });

  it('teaches when there are none', async () => {
    serve(list({ data: [], shown: 0 }));
    renderAppAt('/clusters/k1/kafka/connect');
    expect(await screen.findByText('No connectors')).toBeInTheDocument();
  });

  it('says so when the filter matches nothing', async () => {
    serve(list({ data: [], shown: 0 }));
    renderAppAt('/clusters/k1/kafka/connect?state=FAILED');
    expect(await screen.findByText('No connector matches this filter')).toBeInTheDocument();
  });

  it('states a failure to read', async () => {
    mockKafkaCluster();
    server.use(
      http.get(`${BASE}/connectors`, () =>
        HttpResponse.json(
          { type: 'about:blank', title: 'Error', status: 500, detail: 'The worker broke.' },
          { status: 500 },
        ),
      ),
    );
    renderAppAt('/clusters/k1/kafka/connect');
    expect(await screen.findByText(/The worker broke/)).toBeInTheDocument();
  });

  it('says the list is cut', async () => {
    serve(list({ truncated: true, shown: 2 }));
    renderAppAt('/clusters/k1/kafka/connect');
    expect(await screen.findByText('Not every connector is listed')).toBeInTheDocument();
  });

  it('keeps New connector visible and disabled, with the reason, for a reader', async () => {
    serve(list(), ['connector:read']);
    renderAppAt('/clusters/k1/kafka/connect');
    await screen.findByRole('button', { name: 'New connector' });
    await waitFor(() => expect(screen.getByRole('button', { name: 'New connector' })).toBeDisabled());
    expect(screen.getByRole('button', { name: /Why creating a connector is unavailable/ })).toBeInTheDocument();
  });

  it('creates a connector after a review and a hold, with the etag and the secret in the request only', async () => {
    const calls: { path: string; body: Record<string, unknown> }[] = [];
    serve(list(), undefined, [
      http.get(`${BASE}/plugins`, () =>
        HttpResponse.json(paged([{ class: 'io.example.JdbcSink', type: 'sink', version: '1.0' }])),
      ),
      http.post(`${BASE}/connectors\\:preview`, async ({ request }) => {
        calls.push({ path: 'preview', body: (await request.json()) as never });
        return HttpResponse.json({
          action: 'create',
          connector: 'new-sink',
          changes: [
            { key: 'connection.password', before: null, after: null, masked: true, change: 'added' },
            { key: 'topics', before: null, after: 'orders', masked: false, change: 'added' },
          ],
          errors: [],
          valid: true,
          tasks: [],
          topics: ['orders'],
          words: ['Creates sink connector new-sink (class io.example.JdbcSink) and starts its tasks.'],
          destructive: false,
          etag: 'c1',
        });
      }),
      http.post(`${BASE}/connectors\\:apply`, async ({ request }) => {
        calls.push({ path: 'apply', body: (await request.json()) as never });
        return HttpResponse.json({});
      }),
    ]);
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/connect');
    await user.click(await screen.findByRole('button', { name: 'New connector' }));
    const form = await screen.findByRole('dialog', { name: 'New connector' });
    await user.type(within(form).getByRole('textbox', { name: 'Name' }), 'new-sink');
    await user.click(await within(form).findByLabelText('Connector class'));
    await user.click(await screen.findByRole('option', { name: /io.example.JdbcSink/ }));
    await user.click(within(form).getByRole('button', { name: 'Add a setting' }));
    await user.type(within(form).getByRole('textbox', { name: 'Setting' }), 'connection.password');
    await user.type(within(form).getByLabelText('Value of connection.password'), 's3cret');
    await user.click(within(form).getByRole('button', { name: 'Review change' }));

    const dialog = await screen.findByRole('dialog', { name: 'Create connector new-sink' });
    expect(await within(dialog).findByText(/Creates sink connector new-sink/)).toBeInTheDocument();
    expect(within(dialog).getByText('Hidden (set)')).toBeInTheDocument();
    expect(within(dialog).queryByText('s3cret')).not.toBeInTheDocument();
    await holdButton(within(dialog).getByRole('button', { name: 'Create connector new-sink' }));
    await waitFor(() => expect(calls.map((c) => c.path)).toEqual(['preview', 'apply']));
    expect(calls[0].body).toEqual({
      name: 'new-sink',
      config: { 'connector.class': 'io.example.JdbcSink', 'connection.password': 's3cret' },
    });
    expect(calls[1].body).toMatchObject({ etag: 'c1' });
  });

  it('keeps New connector visible and disabled with the reason when the Connect cluster does not answer', async () => {
    serve(list({ reachable: false, reason: 'Connection refused.', data: [], shown: 0 }));
    renderAppAt('/clusters/k1/kafka/connect');
    await screen.findByText('The Connect cluster is not reachable');
    await waitFor(() => expect(screen.getByRole('button', { name: 'New connector' })).toBeDisabled());
    expect(screen.getByRole('button', { name: /Why creating a connector is unavailable/ })).toBeInTheDocument();
  });
});
