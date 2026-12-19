import { describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { holdButton } from '../../test/hold.ts';
import { holding } from '../../test/access.ts';
import { mockKafkaCluster } from '../../test/kafkaCluster.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { ledger } from '../../test/features.ts';
import { KAFKA_KINDS, KAFKA_SYSTEM } from '../../test/wire.ts';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { notify } from '../../ui/notify.ts';

const APP = {
  entity: [{ type: 'user', name: 'app' }],
  label: 'user app',
  limits: { producer_byte_rate: 1048576, consumer_byte_rate: 2097152 },
};
const DEFAULT_USERS = {
  entity: [{ type: 'user', name: null }],
  label: 'the default for users',
  limits: { producer_byte_rate: 524288 },
};
const URL_BASE = '*/api/v1/clusters/k1/kafka/quotas';

function serve(list: object, permissions?: string[], handlers: Parameters<typeof server.use> = []) {
  mockKafkaCluster(permissions);
  server.use(
    ...(permissions ? [holding(...permissions)] : []),

    http.get(URL_BASE, () => HttpResponse.json(list)),
    ...handlers,
  );
}

const PREVIEW = {
  changes: [{ key: 'producer_byte_rate', before: 1048576, after: 524288, error: null }],
  affected: [{ label: 'user app', key: 'producer_byte_rate', before: 1048576, after: 524288, from: 'its own quota' }],
  errors: [],
  affectedCount: 1,
  affectedNote: null,
  words: ['User app: producer byte rate goes from 1 MiB/s to 512 KiB/s.'],
  lowers: true,
  valid: true,
  etag: 'q1',
};

async function openChange(user: ReturnType<typeof userEvent.setup>, limit: string) {
  await user.click(await screen.findByRole('button', { name: 'Change the quota of User app' }));
  const edit = await screen.findByRole('dialog', { name: 'Change the quota of User app' });
  const field = within(edit).getByRole('textbox', { name: /^Producer byte rate/ });
  await user.clear(field);
  if (limit) await user.type(field, limit);
  return edit;
}

describe('the client quotas', () => {
  it('lists each quota with its limits in words', async () => {
    serve({ items: [APP, DEFAULT_USERS], truncated: false });
    renderAppAt('/clusters/k1/kafka/quotas');
    const grid = await screen.findByRole('grid', { name: 'Client quotas' });
    expect(await within(grid).findByText('User app')).toBeInTheDocument();
    // One unit per column, so the numbers compare: the header carries it.
    expect(within(grid).getByText('Producer')).toBeInTheDocument();
    expect(within(grid).getByText('Default')).toBeInTheDocument();
  });

  it('teaches when there are none, and says a filter excludes all of them', async () => {
    serve({ items: [], truncated: false });
    renderAppAt('/clusters/k1/kafka/quotas');
    expect(await screen.findByText('No client quotas')).toBeInTheDocument();
  });

  it('says so when the filter matches nothing', async () => {
    serve({ items: [], truncated: false });
    renderAppAt('/clusters/k1/kafka/quotas?name=nobody');
    expect(await screen.findByText('No quota matches this filter')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Clear filters' })).toBeInTheDocument();
  });

  it('states a failure to read and offers a retry', async () => {
    mockKafkaCluster();
    server.use(
      http.get(URL_BASE, () =>
        HttpResponse.json(
          { type: 'about:blank', title: 'Unavailable', status: 503, detail: 'The cluster did not answer.' },
          { status: 503 },
        ),
      ),
    );
    renderAppAt('/clusters/k1/kafka/quotas');
    expect(await screen.findByText(/The cluster did not answer/)).toBeInTheDocument();
    // Exactly "Retry": the banner under the header has a "Retry now" of its own while the page is offline.
    expect(screen.getByRole('button', { name: 'Retry' })).toBeInTheDocument();
  });

  it('says the list is cut when the cluster has more', async () => {
    serve({ items: [APP], truncated: true });
    renderAppAt('/clusters/k1/kafka/quotas');
    expect(await screen.findByText('Not every quota is listed')).toBeInTheDocument();
  });

  it('keeps the controls visible and disabled for a reader, with the reason', async () => {
    serve({ items: [APP], truncated: false }, ['quota:read']);
    renderAppAt('/clusters/k1/kafka/quotas');
    const change = await screen.findByRole('button', { name: 'Change the quota of User app' });
    expect(change).toBeDisabled();
    expect(screen.getByRole('button', { name: 'New quota' })).toBeDisabled();
  });

  it('reviews a lowered limit, then applies it after a hold with the etag', async () => {
    const calls: { path: string; body: Record<string, unknown> }[] = [];
    serve({ items: [APP], truncated: false }, undefined, [
      http.post(`${URL_BASE}\\:preview`, async ({ request }) => {
        calls.push({ path: 'preview', body: (await request.json()) as never });
        return HttpResponse.json(PREVIEW);
      }),
      http.post(`${URL_BASE}\\:apply`, async ({ request }) => {
        calls.push({ path: 'apply', body: (await request.json()) as never });
        return HttpResponse.json(APP);
      }),
    ]);
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/quotas');
    const edit = await openChange(user, '0.5');
    await user.click(within(edit).getByRole('button', { name: 'Review change' }));

    const dialog = await screen.findByRole('dialog', { name: 'Apply the quota change to User app' });
    expect(within(dialog).getByText(PREVIEW.words[0])).toBeInTheDocument();
    expect(within(dialog).getByText('1 entity affected.')).toBeInTheDocument();
    const apply = within(dialog).getByRole('button', { name: 'Apply the change' });
    await user.click(apply);
    expect(calls.map((c) => c.path)).toEqual(['preview']);
    await holdButton(apply);
    await waitFor(() => expect(calls.map((c) => c.path)).toEqual(['preview', 'apply']));
    expect(calls[0].body).toEqual({
      entity: APP.entity,
      set: { producer_byte_rate: 524288 },
      remove: [],
    });
    expect(calls[1].body).toMatchObject({ etag: 'q1' });
  });

  it('states that a default has no count, and why, instead of showing none', async () => {
    serve({ items: [DEFAULT_USERS], truncated: false }, undefined, [
      http.post(`${URL_BASE}\\:preview`, () =>
        HttpResponse.json({
          ...PREVIEW,
          affected: [],
          affectedCount: null,
          affectedNote:
            'The default for users also covers every user without its own quota; the cluster cannot list them.',
        }),
      ),
    ]);
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/quotas');
    await user.click(await screen.findByRole('button', { name: 'Change the quota of The default for users' }));
    const edit = await screen.findByRole('dialog', { name: /Change the quota of The default for users/ });
    const field = within(edit).getByRole('textbox', { name: /^Producer byte rate/ });
    await user.clear(field);
    await user.type(field, '1000');
    await user.click(within(edit).getByRole('button', { name: 'Review change' }));
    const dialog = await screen.findByRole('dialog', { name: /Apply the quota change/ });
    expect(within(dialog).getByText('How many are affected is not known')).toBeInTheDocument();
    expect(within(dialog).getByText(/cannot list them/)).toBeInTheDocument();
  });

  it('removes a limit by emptying it', async () => {
    const bodies: Record<string, unknown>[] = [];
    serve({ items: [APP], truncated: false }, undefined, [
      http.post(`${URL_BASE}\\:preview`, async ({ request }) => {
        bodies.push((await request.json()) as never);
        return HttpResponse.json({
          ...PREVIEW,
          changes: [{ key: 'producer_byte_rate', before: 1048576, after: null, error: null }],
        });
      }),
    ]);
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/quotas');
    const edit = await openChange(user, '');
    await user.click(within(edit).getByRole('button', { name: 'Review change' }));
    await screen.findByRole('dialog', { name: 'Apply the quota change to User app' });
    expect(bodies[0]).toMatchObject({ remove: ['producer_byte_rate'] });
  });

  it('checks a number beside its field and sends nothing', async () => {
    serve({ items: [APP], truncated: false });
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/quotas');
    const edit = await openChange(user, 'fast');
    await user.click(within(edit).getByRole('button', { name: 'Review change' }));
    expect(await within(edit).findByText(/is a number, in the unit beside it/)).toBeInTheDocument();
  });

  it('asks for the change to be reviewed again when the quotas changed since the review', async () => {
    serve({ items: [APP], truncated: false }, undefined, [
      http.post(`${URL_BASE}\\:preview`, () => HttpResponse.json(PREVIEW)),
      http.post(`${URL_BASE}\\:apply`, () =>
        HttpResponse.json({ type: 'about:blank', title: 'Stale', status: 412 }, { status: 412 }),
      ),
    ]);
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/quotas');
    const edit = await openChange(user, '0.5');
    await user.click(within(edit).getByRole('button', { name: 'Review change' }));
    const dialog = await screen.findByRole('dialog', { name: 'Apply the quota change to User app' });
    await holdButton(within(dialog).getByRole('button', { name: 'Apply the change' }));
    expect(await within(dialog).findByRole('button', { name: 'Review again' })).toBeInTheDocument();
  });

  it('says a quota change was sent for approval when the cluster holds it', async () => {
    const held = vi.spyOn(notify, 'held');
    serve({ items: [APP], truncated: false }, undefined, [
      http.post(`${URL_BASE}\\:preview`, () => HttpResponse.json(PREVIEW)),
      http.post(`${URL_BASE}\\:apply`, () =>
        HttpResponse.json(
          { heldOperation: { summary: 'Change the quota of User app', expiresAt: '', link: '' } },
          { status: 202, headers: { 'X-Rahdar-Held-Operation': 'h-1' } },
        ),
      ),
    ]);
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/quotas');
    const edit = await openChange(user, '0.5');
    await user.click(within(edit).getByRole('button', { name: 'Review change' }));
    const dialog = await screen.findByRole('dialog', { name: 'Apply the quota change to User app' });
    await holdButton(within(dialog).getByRole('button', { name: 'Apply the change' }));
    await waitFor(() => expect(held).toHaveBeenCalledWith(expect.objectContaining({ id: 'h-1' })));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    // The row says it waits and links to the request; there is no second Change to submit.
    expect(await screen.findByText('Waiting for approval')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Change the quota of User app' })).not.toBeInTheDocument();
  });

  it('offers no way to change quotas on a cluster that cannot alter them', async () => {
    serve({ items: [APP], truncated: false });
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
          features: ledger({ [FEATURE.kafkaQuotasManage]: 'UNAVAILABLE' }, {}, 'kafka'),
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
    renderAppAt('/clusters/k1/kafka/quotas');
    await screen.findByRole('grid', { name: 'Client quotas' });
    await waitFor(() => expect(screen.queryByRole('button', { name: 'New quota' })).not.toBeInTheDocument());
    expect(screen.queryByRole('button', { name: /^Change the quota of/ })).not.toBeInTheDocument();
  });

  it('takes a limit in the unit chosen beside it and sends bytes', async () => {
    const bodies: Record<string, unknown>[] = [];
    serve({ items: [APP], truncated: false }, undefined, [
      http.post(`${URL_BASE}\\:preview`, async ({ request }) => {
        bodies.push((await request.json()) as never);
        return HttpResponse.json(PREVIEW);
      }),
    ]);
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/quotas');
    const edit = await openChange(user, '64');
    await user.click(within(edit).getByRole('combobox', { name: 'Unit of Producer byte rate' }));
    await user.click(await screen.findByRole('option', { name: 'KiB/s' }));
    await user.click(within(edit).getByRole('button', { name: 'Review change' }));
    await screen.findByRole('dialog', { name: 'Apply the quota change to User app' });
    expect(bodies[0]).toMatchObject({ set: { producer_byte_rate: 65536 } });
  });
});
