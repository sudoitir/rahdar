import { http, HttpResponse } from 'msw';
import { Notifications, notifications } from '@mantine/notifications';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import type { SubscriptionView } from './api.ts';
import { QuietMarkDialog } from './QuietMarkDialog.tsx';

const ADDRESS = '*/api/v1/clusters/c1/subscriptions/artemis.queue/audit.copy/quiet-mark';

const queue = (over: Partial<SubscriptionView> = {}) =>
  ({
    id: 'artemis.queue/audit.copy',
    kind: 'artemis.queue',
    name: 'audit.copy',
    backlog: { value: 420, accuracy: 'EXACT' },
    ...over,
  }) as SubscriptionView;

const mark = (quietUpTo: number, note: string | null = null) => ({
  quietUpTo,
  note,
  by: 'alice',
  at: '2026-12-01T10:00:00Z',
});

function open(subscription = queue()) {
  const sent: { method: string; body: unknown }[] = [];
  const onClose = vi.fn();
  server.use(
    http.put(ADDRESS, async ({ request }) => {
      const body = (await request.json()) as { quietUpTo: number };
      sent.push({ method: 'PUT', body });
      return HttpResponse.json(mark(body.quietUpTo));
    }),
    http.delete(ADDRESS, () => {
      sent.push({ method: 'DELETE', body: null });
      return new HttpResponse(null, { status: 204 });
    }),
  );
  renderWithProviders(
    <>
      <Notifications />
      <QuietMarkDialog clusterId="c1" subscription={subscription} opened onClose={onClose} />
    </>,
  );
  return { sent, onClose, user: userEvent.setup() };
}

const save = () => screen.getByRole('button', { name: 'Save' });

afterEach(() => notifications.clean());

describe('what it means that nobody consumes a subscription', () => {
  it('offers a round limit above what waits now, and keeps the note', async () => {
    const { sent, onClose, user } = open();
    expect(await screen.findByRole('radio', { name: 'Fine, up to a limit' })).toBeChecked();
    expect(screen.getByRole('textbox', { name: 'Messages that may wait' })).toHaveValue('1,000 messages');
    expect(screen.getByText('420 waiting now')).toBeInTheDocument();
    await user.type(screen.getByRole('textbox', { name: 'Note' }), 'Read once a month');
    await user.click(save());
    await waitFor(() => expect(onClose).toHaveBeenCalled());
    expect(sent).toEqual([{ method: 'PUT', body: { quietUpTo: 1000, note: 'Read once a month' } }]);
  });

  it('sends 0 where consumers are always expected', async () => {
    const { sent, user } = open();
    await user.click(await screen.findByRole('radio', { name: 'Always a problem' }));
    expect(screen.queryByRole('textbox', { name: 'Messages that may wait' })).not.toBeInTheDocument();
    await user.click(save());
    await waitFor(() => expect(sent).toEqual([{ method: 'PUT', body: { quietUpTo: 0, note: null } }]));
  });

  it('takes a mark back, and asks nothing of the server where there is none', async () => {
    const marked = open(queue({ quietMark: mark(500, 'Audit') }));
    expect(await screen.findByText('Last set by alice')).toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: 'Note' })).toHaveValue('Audit');
    await marked.user.click(screen.getByRole('radio', { name: "As the broker's settings say" }));
    await marked.user.click(save());
    await waitFor(() => expect(marked.sent).toEqual([{ method: 'DELETE', body: null }]));
  });

  it('puts the earlier answer back with Undo', async () => {
    const { sent, user } = open(queue({ quietMark: mark(500, 'Audit') }));
    await user.click(await screen.findByRole('radio', { name: 'Always a problem' }));
    await user.click(save());
    await user.click(await screen.findByRole('button', { name: 'Undo' }));
    await waitFor(() => expect(sent).toHaveLength(2));
    expect(sent[1]).toEqual({ method: 'PUT', body: { quietUpTo: 500, note: 'Audit' } });
  });

  it('offers no settings where the broker names no dead-letter queues: without a mark consumers are expected', async () => {
    const { sent, user } = open(queue({ kind: 'kafka.group-topic', quietMark: mark(500) }));
    await user.click(await screen.findByRole('radio', { name: 'Always a problem' }));
    expect(screen.queryByRole('radio', { name: "As the broker's settings say" })).not.toBeInTheDocument();
    await user.click(save());
    await waitFor(() => expect(sent).toEqual([{ method: 'DELETE', body: null }]));
  });

  it('closes without a request where the settings speak already', async () => {
    const { sent, onClose, user } = open();
    await user.click(await screen.findByRole('radio', { name: "As the broker's settings say" }));
    await user.click(save());
    expect(onClose).toHaveBeenCalled();
    expect(sent).toEqual([]);
  });

  it('says what is wrong with an empty limit and stays open', async () => {
    const { sent, onClose, user } = open();
    await user.clear(await screen.findByRole('textbox', { name: 'Messages that may wait' }));
    await user.click(save());
    expect(await screen.findByText('Enter how many messages may wait, 1 or more.')).toBeInTheDocument();
    expect(onClose).not.toHaveBeenCalled();
    expect(sent).toEqual([]);
  });

  it('keeps the dialog and the reason when the server refuses', async () => {
    const { onClose, user } = open();
    server.use(
      http.put(ADDRESS, () =>
        HttpResponse.json({ title: 'Conflict', status: 409, detail: 'Somebody else changed it.' }, { status: 409 }),
      ),
    );
    await user.click(save());
    expect(await screen.findByText(/Somebody else changed it/)).toBeInTheDocument();
    expect(onClose).not.toHaveBeenCalled();
  });
});
