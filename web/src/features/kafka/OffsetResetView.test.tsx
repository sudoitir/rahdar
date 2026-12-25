import { describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { holdButton, holdByKeyboard } from '../../test/hold.ts';
import { operationDetail } from '../../kernel/operations/fixtures.ts';
import { mockKafkaCluster } from '../../test/kafkaCluster.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';

const RESET = '/clusters/k1/kafka/groups/billing/reset';

function detail(over: object = {}) {
  return {
    id: 'billing',
    type: 'classic',
    state: 'EMPTY',
    readOnly: null,
    members: [],
    sampledAt: new Date().toISOString(),
    topics: [
      {
        topic: 'orders',
        deleted: false,
        partitions: [
          { partition: 0, committed: 10, end: 100, lag: 90, reason: null },
          { partition: 1, committed: null, end: 50, lag: null, reason: 'No offset has been committed here.' },
        ],
      },
      { topic: 'payments', deleted: false, partitions: [{ partition: 0, committed: 1, end: 11, lag: 10 }] },
      { topic: 'old-orders', deleted: true, partitions: [{ partition: 0, committed: 5, end: 5, lag: 0 }] },
    ],
    ...over,
  };
}

const PLAN = {
  partitions: [
    { topic: 'orders', partition: 0, current: 10, next: 0, skipped: 0, reread: 10, note: null },
    { topic: 'orders', partition: 1, current: null, next: 0, skipped: 0, reread: 0, note: 'Nothing was committed.' },
  ],
  members: [],
  blocked: null,
  etag: 'etag-1',
};

const DONE = {
  partitions: PLAN.partitions,
  moved: 2,
  movedTopics: ['orders'],
  notMovedTopics: [],
  unconfirmedTopics: [],
};

/** The operation of a reset, as its page reads it. */
const ran = (group = 'billing') =>
  operationDetail(
    { display: [{ label: 'Group', from: null, to: group }] },
    { id: 'op-1', type: 'subscription.seek', state: 'SUCCEEDED' },
  );

/** Serves the group, and records what the page asks to preview and to reset. */
function serve(answers: { group?: () => object; plan?: () => object; reset?: () => Response } = {}) {
  const asked: { step: 'preview' | 'reset'; body: Record<string, unknown> }[] = [];
  mockKafkaCluster();
  server.use(
    http.get('*/api/v1/operations/op-1', () => HttpResponse.json(ran())),
    http.get('*/api/v1/clusters/k1/kafka/groups/billing', () => HttpResponse.json((answers.group ?? detail)())),
    http.post('*/api/v1/clusters/k1/kafka/groups/billing/offsets\\:preview', async ({ request }) => {
      asked.push({ step: 'preview', body: (await request.json()) as never });
      return HttpResponse.json((answers.plan ?? (() => PLAN))());
    }),
    http.post('*/api/v1/clusters/k1/kafka/groups/billing/offsets\\:reset', async ({ request }) => {
      asked.push({ step: 'reset', body: (await request.json()) as never });
      return answers.reset?.() ?? HttpResponse.json(DONE, { headers: { 'X-Rahdar-Operation': 'op-1' } });
    }),
  );
  return asked;
}

async function moveTo(user: ReturnType<typeof userEvent.setup>, target: string) {
  await user.click(await screen.findByRole('combobox', { name: 'Move to' }));
  await user.click(await screen.findByRole('option', { name: target }));
}

const hold = (name = 'Reset 2 partitions') => screen.findByRole('button', { name });

describe('resetting the offsets of a group', () => {
  it('opens from the group, chooses nothing for the operator, and shows what moves once a position is chosen', async () => {
    const asked = serve();
    const user = userEvent.setup();
    const { router } = renderAppAt('/clusters/k1/kafka/groups/billing');
    await user.click(await screen.findByRole('link', { name: 'Reset offsets…' }));

    expect(await screen.findByRole('heading', { level: 1, name: 'Reset the offsets of billing' })).toBeInTheDocument();
    expect(await screen.findByRole('combobox', { name: 'Move to' })).toHaveValue('');
    expect(screen.queryByRole('button', { name: /^Reset/ })).not.toBeInTheDocument();
    expect(asked).toEqual([]);

    await moveTo(user, 'The earliest offset');
    const table = await screen.findByRole('table', { name: 'Partitions the reset would move' });
    expect(within(table).getByText('Nothing was committed.')).toBeInTheDocument();
    expect(screen.getByText('Moves 2 partitions: skips 0 records and reads 10 records again.')).toBeInTheDocument();
    // What cannot be put back is said before, not after.
    expect(
      screen.getByText(/You can put the offsets back afterwards. 1 partition had none, so it stays./),
    ).toBeVisible();
    expect(router.state.location.search).toEqual({ to: 'earliest' });
  });

  it('resets what it showed, from the keyboard, then follows the group until its consumers are back', async () => {
    let group = detail();
    const asked = serve({ group: () => group });
    const { router } = renderAppAt(`${RESET}?to=earliest`);

    const button = await hold();
    await waitFor(() => expect(button).toBeEnabled());
    await holdByKeyboard(button);

    expect(await screen.findByText('Waiting for a member to join. Start the consumers again.')).toBeInTheDocument();
    expect(screen.getByText('100')).toBeInTheDocument();
    expect(screen.getByText('1 partition not known')).toBeInTheDocument();
    expect(asked.at(-1)).toEqual({
      step: 'reset',
      body: { to: 'earliest', etag: 'etag-1', topics: ['orders', 'payments'] },
    });
    expect(screen.getByRole('link', { name: 'Put it back, or see what ran' })).toHaveAttribute(
      'href',
      '/operations/op-1',
    );
    // A reload shows the same, and never the armed form again.
    expect(router.state.location.search).toEqual({ done: 'op-1' });

    group = detail({
      members: [{ id: 'm1', clientId: 'c', host: 'h', assignments: [] }],
      topics: [{ topic: 'orders', deleted: false, partitions: [{ partition: 0, committed: 60, end: 100, lag: 40 }] }],
    });
    expect(await screen.findByText('The group is reading again.', {}, { timeout: 6000 })).toBeInTheDocument();
    expect(screen.getByText('40')).toBeInTheDocument();
    expect(screen.getByText('60 fewer than before')).toBeInTheDocument();
  }, 15_000);

  it('opens the same preview from a link, and asks only for the topics chosen', async () => {
    const asked = serve();
    renderAppAt(`${RESET}?to=offset&value=7&topics=%5B%22orders%22%5D`);

    await hold();
    expect(screen.getByRole('textbox', { name: 'Offset' })).toHaveValue('7');
    expect(asked).toEqual([{ step: 'preview', body: { to: 'offset', value: '7', topics: ['orders'] } }]);
  });

  it('never offers the preview of another offset while one is typed, and refuses what is not a number', async () => {
    const asked = serve();
    const user = userEvent.setup();
    renderAppAt(`${RESET}?to=offset&value=7`);
    await hold();

    await user.type(screen.getByRole('textbox', { name: 'Offset' }), '5');
    expect(screen.queryByRole('button', { name: 'Reset 2 partitions' })).not.toBeInTheDocument();
    await hold();
    expect(asked.at(-1)?.body).toMatchObject({ to: 'offset', value: '75' });

    await user.type(screen.getByRole('textbox', { name: 'Offset' }), 'x');
    expect(await screen.findByText('Enter a whole number, such as 120.')).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('heading', { name: 'What moves' })).not.toBeInTheDocument());
  });

  it('names who holds the group, and offers the reset as soon as they have left', async () => {
    let plan: object = {
      ...PLAN,
      members: ['consumer-1', 'consumer-2'],
      blocked: 'The group has 2 members. Stop them before resetting.',
    };
    serve({ plan: () => plan });
    renderAppAt(`${RESET}?to=earliest`);

    expect(await screen.findByText('This group cannot be reset right now')).toBeInTheDocument();
    expect(screen.getByText('Members: consumer-1, consumer-2.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^Reset/ })).not.toBeInTheDocument();
    expect(screen.queryByRole('table', { name: 'Partitions the reset would move' })).not.toBeInTheDocument();

    plan = PLAN;
    expect(await screen.findByRole('button', { name: 'Reset 2 partitions' }, { timeout: 8000 })).toBeInTheDocument();
  }, 15_000);

  it('does not offer a position that a partition cannot move to', async () => {
    serve({
      plan: () => ({
        ...PLAN,
        partitions: [
          PLAN.partitions[0],
          { topic: 'orders', partition: 1, current: 3, skipped: 0, reread: 0, refused: 'Offset 99 is beyond the end.' },
        ],
      }),
    });
    renderAppAt(`${RESET}?to=earliest`);

    const table = await screen.findByRole('table', { name: 'Partitions the reset would move' });
    expect(within(table).getByText('Offset 99 is beyond the end.')).toBeInTheDocument();
    expect(await hold('Reset 1 partition')).toBeDisabled();
    expect(screen.getByText(/1 partition cannot move there/)).toBeInTheDocument();
  });

  it('shows the new state when the group changed under the hold, and asks for another hold', async () => {
    let plan: object = PLAN;
    const asked = serve({
      plan: () => plan,
      reset: () => HttpResponse.json({ title: 'Precondition failed', detail: 'The group changed.' }, { status: 412 }),
    });
    renderAppAt(`${RESET}?to=earliest`);
    const button = await hold();
    await waitFor(() => expect(button).toBeEnabled());
    plan = { ...PLAN, partitions: [PLAN.partitions[0]], etag: 'etag-2' };
    await holdButton(button);

    expect(await screen.findByText('The group changed, so nothing was moved')).toBeInTheDocument();
    await holdButton(await hold('Reset 1 partition'));
    await waitFor(() =>
      expect(asked.filter((a) => a.step === 'reset').map((a) => a.body.etag)).toEqual(['etag-1', 'etag-2']),
    );
  });

  it('says why the system refused, and which topics moved when it stopped part way', async () => {
    let answer = HttpResponse.json(
      {
        title: 'Bad request',
        detail: 'Some offsets are out of range.',
        errors: [{ field: 'orders-0', message: 'beyond the end (100)' }],
      },
      { status: 400 },
    );
    serve({ reset: () => answer });
    renderAppAt(`${RESET}?to=earliest`);
    const button = await hold();
    await waitFor(() => expect(button).toBeEnabled());
    await holdButton(button);
    expect(await screen.findByText('orders-0: beyond the end (100)')).toBeInTheDocument();

    answer = HttpResponse.json(
      { ...DONE, notMovedTopics: ['payments'], failure: 'The group coordinator moved.' },
      { headers: { 'X-Rahdar-Operation': 'op-1' } },
    ) as typeof answer;
    await waitFor(() => expect(button).toBeEnabled());
    await holdButton(button);
    expect(await screen.findByText('Partly reset: The group coordinator moved.')).toBeInTheDocument();
    expect(screen.getByText('1 of 2 topics moved')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Put back what moved, or see what ran' })).toHaveAttribute(
      'href',
      '/operations/op-1',
    );
    // What it showed before is no longer what would move.
    expect(screen.queryByRole('button', { name: /^Reset/ })).not.toBeInTheDocument();
  });

  it('names the topics when one the group still has offsets on was deleted', async () => {
    const asked = serve();
    renderAppAt(`${RESET}?to=earliest`);
    await hold();

    // "All" would include old-orders, which no longer exists and cannot be moved.
    expect(asked[0].body).toEqual({ to: 'earliest', topics: ['orders', 'payments'] });
  });

  it('keeps the choices as they are while the reset runs, so its outcome is not lost', async () => {
    let finish: () => void = () => {};
    const running = new Promise<void>((resolve) => (finish = resolve));
    serve();
    server.use(
      http.post('*/api/v1/clusters/k1/kafka/groups/billing/offsets\\:reset', async () => {
        await running;
        return HttpResponse.json(DONE, { headers: { 'X-Rahdar-Operation': 'op-1' } });
      }),
    );
    renderAppAt(`${RESET}?to=earliest`);
    const button = await hold();
    await waitFor(() => expect(button).toBeEnabled());
    await holdButton(button);

    await waitFor(() => expect(screen.getByRole('combobox', { name: 'Move to' })).toBeDisabled());
    finish();
    expect(await screen.findByRole('heading', { name: 'Offsets moved' })).toBeInTheDocument();
  });

  it('does not show an old plan as current when it could not be read again', async () => {
    let reads = 0;
    serve({ reset: () => HttpResponse.json({ title: 'Precondition failed' }, { status: 412 }) });
    server.use(
      http.post('*/api/v1/clusters/k1/kafka/groups/billing/offsets\\:preview', () => {
        reads += 1;
        return reads === 1
          ? HttpResponse.json(PLAN)
          : HttpResponse.json({ title: 'Unreachable', detail: 'No broker answered.' }, { status: 503 });
      }),
    );
    renderAppAt(`${RESET}?to=earliest`);
    const button = await hold();
    await waitFor(() => expect(button).toBeEnabled());
    await holdButton(button);

    expect(await screen.findByText(/No broker answered/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^Reset/ })).not.toBeInTheDocument();
  });

  it('does not say the offsets moved for an operation that is not a reset of this group', async () => {
    serve();
    server.use(http.get('*/api/v1/operations/op-1', () => HttpResponse.json(ran('another'))));
    renderAppAt(`${RESET}?done=op-1`);

    expect(await screen.findByRole('combobox', { name: 'Move to' })).toHaveValue('');
    expect(screen.queryByText('Offsets moved')).not.toBeInTheDocument();
  });

  it('says why at its address when the offsets cannot be changed, and asks for no preview', async () => {
    const asked = serve({ group: () => detail({ type: 'share', readOnly: 'A share group has no offsets to reset.' }) });
    renderAppAt(`${RESET}?to=earliest`);

    expect(await screen.findByText('A share group has no offsets to reset.')).toBeInTheDocument();
    expect(asked).toEqual([]);
  });

  it('names a topic the cluster did not confirm apart from one that did not move', async () => {
    serve({
      reset: () =>
        HttpResponse.json({
          ...DONE,
          unconfirmedTopics: ['payments'],
          notMovedTopics: ['refunds'],
          failure: 'Nothing answered in time.',
        }),
    });
    renderAppAt(`${RESET}?to=earliest`);
    await holdButton(await hold());
    expect(await screen.findByText('Not confirmed')).toBeInTheDocument();
    expect(screen.getByText('1 of 3 topics moved')).toBeInTheDocument();
  });
});
