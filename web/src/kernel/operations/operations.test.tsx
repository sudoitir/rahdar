import { beforeEach, describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderAppAt } from '../../test/render.tsx';
import { mockKafkaCluster } from '../../test/kafkaCluster.ts';
import { holdButton } from '../../test/hold.ts';
import { server } from '../../test/setup.ts';
import { detail, HELD_ID } from '../approvals/fixtures.ts';
import type { Operation, OperationDetail, OperationPlan } from './api.ts';
import { operation, OPERATION_ID, operationDetail } from './fixtures.ts';
import { operationsSearch } from './search.ts';
import { actionWords, affectedLabel, tookLabel, whereFrom } from './words.ts';

beforeEach(() => mockKafkaCluster());

function serveList(rows: Operation[], next: string | null = null) {
  const asked: URLSearchParams[] = [];
  server.use(
    http.get('*/api/v1/operations', ({ request }) => {
      asked.push(new URL(request.url).searchParams);
      return HttpResponse.json({ data: rows, pageSize: 50, hasNext: next !== null, next });
    }),
  );
  return asked;
}

function serveOne(...views: OperationDetail[]) {
  let gets = 0;
  server.use(http.get('*/api/v1/operations/:id', () => HttpResponse.json(views[Math.min(gets++, views.length - 1)])));
}

function plan(): OperationPlan {
  return {
    type: 'subscription.seek',
    typeVersion: 1,
    summary: 'Reset offsets of group analytics to an offset for each of 3 partitions on events',
    display: [{ label: 'Group', from: null, to: 'analytics' }],
    traits: ['DESTRUCTIVE'],
    effect: { count: 3, unit: 'partitions', detail: null },
    reversible: true,
    outcome: 'RUN',
    policy: null,
    reason: null,
    etag: 'e1',
  };
}

function gate(armed: boolean) {
  server.use(
    http.get('*/api/v1/gate/status', () =>
      HttpResponse.json({
        armed,
        providerId: armed ? 'p' : null,
        attached: armed,
        breakGlass: false,
        enforcing: armed,
        approvers: 2,
        quorate: true,
        ungatedReplicas: 0,
      }),
    ),
  );
}

describe('the operations list', () => {
  it('opens on every operation, with who made it, from where and how it ended', async () => {
    gate(false);
    const asked = serveList([
      operation(),
      operation({ id: 'o2', state: 'PARTIAL', summary: 'Purge queue orders on eu', username: 'ci', origin: 'API' }),
    ]);
    renderAppAt('/operations');

    const link = await screen.findByRole('link', { name: 'Reset offsets of group analytics to latest on events' });
    const table = screen.getByRole('table', { name: 'Operations' });
    expect(link).toHaveAttribute('href', `/operations/${OPERATION_ID}`);
    expect(within(table).getByText('Done')).toBeInTheDocument();
    expect(within(table).getByText('Partly done')).toBeInTheDocument();
    expect(within(table).getByText('alice')).toBeInTheDocument();
    expect(asked[0]?.get('scope')).toBe('ALL');
    // Nobody waits for a decision while approvals are off.
    expect(screen.queryByRole('tab', { name: 'Waiting for me' })).not.toBeInTheDocument();
  });

  it('narrows to what went wrong, and keeps that in the address', async () => {
    gate(true);
    const asked = serveList([]);
    const { router } = renderAppAt('/operations?tab=mine');
    const user = userEvent.setup();
    expect(await screen.findByRole('tab', { name: 'Waiting for me' })).toBeInTheDocument();
    expect(await screen.findByText('You have made no changes yet')).toBeInTheDocument();

    await user.click(screen.getByRole('combobox', { name: 'Show' }));
    await user.click(await screen.findByRole('option', { name: 'Went wrong' }));

    await waitFor(() => expect(router.state.location.search).toEqual({ tab: 'mine', show: 'wrong' }));
    expect(await screen.findByText('No operation matches')).toBeInTheDocument();
    expect(asked.at(-1)?.getAll('state')).toEqual(['PARTIAL', 'FAILED', 'REFUSED', 'OUTCOME_UNKNOWN']);
    expect(asked.at(-1)?.get('scope')).toBe('MINE');
  });

  it('sends the old approval addresses here', async () => {
    gate(true);
    serveList([]);
    serveOne(operationDetail());
    server.use(http.get('*/api/v1/held-operations', () => HttpResponse.json({ items: [], next: null })));
    const list = renderAppAt('/approvals');
    await waitFor(() => expect(list.router.state.location.pathname).toBe('/operations'));
    expect(list.router.state.location.search).toEqual({ tab: 'waiting' });
    list.unmount();

    const one = renderAppAt(`/approvals/${OPERATION_ID}`);
    await waitFor(() => expect(one.router.state.location.pathname).toBe(`/operations/${OPERATION_ID}`));
  });
});

describe('an operation', () => {
  it('says what it changed, who made it, how much and each step', async () => {
    serveOne(operationDetail());
    renderAppAt(`/operations/${OPERATION_ID}`);

    expect(
      await screen.findByRole('heading', { level: 1, name: 'Reset offsets of group analytics to latest on events' }),
    ).toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 2, name: 'What it changed' })).toBeInTheDocument();
    expect(screen.getByText('Took 1.4 s')).toBeInTheDocument();
    expect(screen.getByText('Console')).toBeInTheDocument();
    const steps = screen.getByRole('table', { name: 'Steps' });
    expect(within(steps).getByText('Reset group offsets')).toBeInTheDocument();
  });

  it('says how many steps are where the reader has no access, also when that is all of them', async () => {
    serveOne(operationDetail({ stepsElsewhere: 2 }));
    const some = renderAppAt(`/operations/${OPERATION_ID}`);
    expect(await screen.findByText('2 more steps are where you have no access.')).toBeInTheDocument();
    expect(screen.getByRole('table', { name: 'Steps' })).toBeInTheDocument();
    some.unmount();

    serveOne(operationDetail({ steps: [], stepsElsewhere: 1 }));
    renderAppAt(`/operations/${OPERATION_ID}`);
    expect(await screen.findByText('1 step is where you have no access.')).toBeInTheDocument();
    expect(screen.queryByRole('table', { name: 'Steps' })).not.toBeInTheDocument();
  });

  it('says a partial result is partial, with its cause', async () => {
    serveOne(operationDetail({}, { state: 'PARTIAL', error: 'The coordinator moved.' }));
    renderAppAt(`/operations/${OPERATION_ID}`);

    expect(await screen.findByText('Part of it was not done')).toBeInTheDocument();
    expect(screen.getByText(/The coordinator moved\. What was done stays done\./)).toBeInTheDocument();
  });

  it('lists each cause of a partial result on a line of its own', async () => {
    serveOne(
      operationDetail(
        {},
        { state: 'PARTIAL', error: '2 of 4 queues succeeded.\nBroker b did not answer: q.1.\nRefused: q.2.' },
      ),
    );
    renderAppAt(`/operations/${OPERATION_ID}`);

    const causes = within(await screen.findByRole('list', { name: 'Causes' })).getAllByRole('listitem');
    expect(causes.map((cause) => cause.textContent)).toEqual(['Broker b did not answer: q.1.', 'Refused: q.2.']);
    expect(screen.getByText(/2 of 4 queues succeeded\. What was done stays done\./)).toBeInTheDocument();
  });

  it('never shows an unknown count as zero', async () => {
    serveOne(operationDetail({}, { affected: null }));
    renderAppAt(`/operations/${OPERATION_ID}`);

    expect(await screen.findByText('Not reported')).toBeInTheDocument();
  });

  it('follows one that is running until it ends', async () => {
    serveOne(operationDetail({ steps: [] }, { state: 'RUNNING', endedAt: null, affected: null }), operationDetail());
    renderAppAt(`/operations/${OPERATION_ID}`);

    expect(await screen.findByText('Running')).toBeInTheDocument();
    expect(await screen.findByText('Took 1.4 s', undefined, { timeout: 5_000 })).toBeInTheDocument();
  });

  it('shows a held one as its request, and how the run ended once the request is done', async () => {
    const { steps } = operationDetail();
    serveOne(
      operationDetail(
        { mine: false, steps: [...steps, { ...steps[0], id: 42, outcome: 'FAILURE' }] },
        { id: HELD_ID, held: true, state: 'PARTIAL', error: 'Two queues are gone.' },
      ),
    );
    server.use(http.get('*/api/v1/held-operations/:id', () => HttpResponse.json(detail({}, { state: 'SUCCEEDED' }))));
    renderAppAt(`/operations/${HELD_ID}`);

    expect(await screen.findByRole('list', { name: 'Progress' })).toBeInTheDocument();
    expect(screen.getAllByText('Partly done')).toHaveLength(2);
    expect(screen.getByText(/Two queues are gone\./)).toBeInTheDocument();
    expect(screen.getByRole('table', { name: 'Steps' })).toBeInTheDocument();
  });

  it('puts back what it changed, after showing what that would do now', async () => {
    const input = { clusterId: 'k1', group: 'analytics', to: 'offsets', offsets: { orders: { '0': 5 } } };
    const asked: unknown[] = [];
    server.use(
      http.get('*/api/v1/operations/:id', ({ params }) =>
        HttpResponse.json(
          params.id === 'back'
            ? operationDetail({}, { id: 'back', summary: 'Reset offsets of group analytics to an offset for each' })
            : operationDetail({
                wayBack: { type: 'subscription.seek', input, note: '1 partition had no offset before.' },
              }),
        ),
      ),
      http.post('*/api/v1/operations/types/subscription.seek/preview', async ({ request }) => {
        asked.push(await request.json());
        return HttpResponse.json(plan());
      }),
      http.post('*/api/v1/operations/types/subscription.seek/run', async ({ request }) => {
        asked.push(await request.json());
        return HttpResponse.json(operationDetail({}, { id: 'back' }));
      }),
    );
    const { router } = renderAppAt(`/operations/${OPERATION_ID}`);
    const user = userEvent.setup();

    expect(await screen.findByText('1 partition had no offset before.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Put it back…' }));
    const dialog = await screen.findByRole('dialog', { name: 'Put it back' });
    expect(within(dialog).getByText('Affects 3 partitions.')).toBeInTheDocument();
    await holdButton(within(dialog).getByRole('button', { name: /Put back/ }));

    await waitFor(() => expect(router.state.location.pathname).toBe('/operations/back'));
    expect(asked).toEqual([{ input }, { input, etag: 'e1' }]);
  });

  it('asks for a new look when the state moved, and says when a second person must approve', async () => {
    serveOne(operationDetail({ wayBack: { type: 'subscription.seek', input: { group: 'a' }, note: null } }));
    let previews = 0;
    server.use(
      http.post('*/api/v1/operations/types/subscription.seek/preview', () => {
        previews += 1;
        return HttpResponse.json({ ...plan(), traits: [], outcome: previews === 1 ? 'RUN' : 'HOLD' });
      }),
      http.post('*/api/v1/operations/types/subscription.seek/run', () =>
        HttpResponse.json({ type: 'https://x/problems/stale-preview', title: 'Stale', status: 412 }, { status: 412 }),
      ),
    );
    renderAppAt(`/operations/${OPERATION_ID}`);
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Put it back…' }));
    await user.click(await screen.findByRole('button', { name: 'Put back' }));
    await user.click(await screen.findByRole('button', { name: 'Review again' }));

    expect(await screen.findByRole('button', { name: 'Request approval' })).toBeInTheDocument();
    expect(screen.getByText('It runs once a second person approves it.')).toBeInTheDocument();
  });

  it('says when nothing can be put back', async () => {
    serveOne(operationDetail({ wayBack: { type: null, input: null, note: 'It changed too much.' } }));
    renderAppAt(`/operations/${OPERATION_ID}`);

    expect(await screen.findByText('It changed too much.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Put it back…' })).not.toBeInTheDocument();
  });

  it('says one that does not exist, or is not the reader’s to see, cannot be shown', async () => {
    server.use(
      http.get('*/api/v1/operations/:id', () =>
        HttpResponse.json({ type: 'https://x/problems/not-found', title: 'Not found', status: 404 }, { status: 404 }),
      ),
    );
    renderAppAt(`/operations/${OPERATION_ID}`);

    expect(await screen.findByRole('heading', { level: 1, name: 'Operation not found' })).toBeInTheDocument();
  });
});

describe('the words of an operation', () => {
  it('names what was counted where that is known', () => {
    const step = (action: string) => [{ ...operationDetail().steps[0], action }];
    expect(affectedLabel(58_771, 'bulk.execute', step('bulk.purge'))).toBe('58,771 messages deleted');
    expect(affectedLabel(1, 'message.move', [])).toBe('1 message moved');
    expect(affectedLabel(3, 'bulk.execute', step('bulk.pause'))).toBe('3 affected');
  });

  it('reads its address, origin, action and duration', () => {
    expect(operationsSearch({ tab: 'x', show: 'nope' })).toEqual({});
    expect(operationsSearch({ tab: 'waiting', show: 'wrong' })).toEqual({ tab: 'waiting' });
    expect(whereFrom({ origin: 'AGENT', tokenName: 'ci' })).toBe('Assistant, with token ci');
    expect(whereFrom({ origin: 'SYSTEM', tokenName: null })).toBe('Automatic');
    expect(actionWords('RESET_GROUP_OFFSETS')).toBe('Reset group offsets');
    expect(tookLabel('2026-12-21T10:00:00Z', '2026-12-21T10:03:05Z')).toBe('3m 05s');
  });
});
