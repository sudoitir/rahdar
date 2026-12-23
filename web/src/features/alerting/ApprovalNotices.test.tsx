import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { Notifications, notifications } from '@mantine/notifications';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { paged } from '../../kernel/api/paging.ts';
import { holdButton, holdByKeyboard } from '../../test/hold.ts';
import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { ApprovalNotices } from './ApprovalNotices.tsx';
import { EVENTS, eventsText, stateOf, toldRows, unheard, type NoticeRoute } from './approvalNotices.ts';

const channel = (over: Record<string, unknown> = {}) => ({
  id: 'ch1',
  name: 'on-call',
  kind: 'SLACK',
  config: '{}',
  enabled: true,
  hasSecret: true,
  boundRuleCount: 0,
  health: null,
  ...over,
});
const route = (over: Partial<NoticeRoute> = {}): NoticeRoute => ({
  channelId: 'ch1',
  channel: 'on-call',
  channelKind: 'SLACK',
  channelEnabled: true,
  events: ['REQUESTED'],
  content: 'SUMMARY',
  environmentIds: [],
  clusterIds: [],
  state: 'SENDING',
  standsAsideFor: null,
  alsoToldBy: null,
  linked: true,
  updatedAt: '2026-12-20T09:00:00Z',
  updatedBy: 'alice',
  ...over,
});

function serve({
  channels = [channel()],
  routes = [route()],
  permissions = ['alert:read', 'alert:write', 'cluster:read', 'environment:read'],
}: { channels?: object[]; routes?: NoticeRoute[]; permissions?: string[] } = {}) {
  server.use(
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'ops',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions }],
      }),
    ),
    http.get('*/api/v1/channels', () => HttpResponse.json(paged(channels))),
    http.get('*/api/v1/approval-notice-routes', () =>
      HttpResponse.json({ data: routes, pageSize: routes.length, hasNext: false, next: null }),
    ),
    http.get('*/api/v1/environments', () => HttpResponse.json(paged([{ id: 'e1', name: 'production', sortOrder: 1 }]))),
    http.get('*/api/v1/clusters', () => HttpResponse.json(paged([]))),
  );
}

const show = () =>
  renderWithProviders(
    <>
      <Notifications />
      <ApprovalNotices />
    </>,
  );

beforeEach(() => serve());
afterEach(() => act(() => notifications.clean()));

describe('what channels are told', () => {
  it('has a row for every channel, also one that is told nothing', async () => {
    serve({
      channels: [channel({ id: 'ch2', name: 'audit' }), channel()],
      routes: [route({ environmentIds: ['e1'] })],
    });
    show();

    const rows = await screen.findAllByRole('row', { name: /on-call|audit/ });
    expect(rows[0]).toHaveTextContent('on-call');
    await waitFor(() => expect(rows[0]).toHaveTextContent('production'));
    expect(rows[0]).toHaveTextContent('Waits for a decision');
    expect(rows[1]).toHaveTextContent('Told nothing');
    expect(within(rows[1]).getByRole('button', { name: 'Choose what audit is told' })).toBeEnabled();
    expect(screen.getByText('Some requests reach no channel')).toBeInTheDocument();
  });

  it('says that no channel is told, and warns of nothing else', async () => {
    serve({ routes: [] });
    show();
    expect(await screen.findByText(/No channel is told about approval requests/)).toBeInTheDocument();
    expect(screen.queryByText('No channel hears that a request waits')).not.toBeInTheDocument();
  });

  it('warns that messages have no link', async () => {
    serve({ routes: [route({ linked: false })] });
    show();
    expect(await screen.findByText('Messages have no link to the request')).toBeInTheDocument();
  });

  it('starts a new route with what somebody has to act on', async () => {
    serve({ routes: [] });
    let body: unknown;
    server.use(
      http.put('*/api/v1/approval-notice-routes/ch1', async ({ request }) => {
        body = await request.json();
        return HttpResponse.json(route());
      }),
    );
    show();
    await userEvent.click(await screen.findByRole('button', { name: 'Choose what on-call is told' }));
    const dialog = await screen.findByRole('dialog', { name: 'Tell on-call' });
    expect(within(dialog).queryByRole('checkbox', { name: /Stay silent/ })).not.toBeInTheDocument();
    await userEvent.click(within(dialog).getByRole('radio', { name: /Only that there is a request/ }));
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save' }));

    await waitFor(() =>
      expect(body).toEqual({
        events: ['REQUESTED', 'EXPIRED', 'FAILED', 'REFUSED', 'OUTCOME_UNKNOWN'],
        content: 'MINIMAL',
        environmentIds: [],
        clusterIds: [],
      }),
    );
  });

  it('needs at least one event', async () => {
    show();
    await userEvent.click(await screen.findByRole('button', { name: 'Change what on-call is told' }));
    const dialog = await screen.findByRole('dialog', { name: 'Tell on-call' });
    await userEvent.click(within(dialog).getByRole('checkbox', { name: 'Waits for a decision' }));
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save' }));
    expect(await within(dialog).findByText('Choose at least one.')).toBeInTheDocument();
  });

  it('can be silent for a plugin that tells the channel too', async () => {
    serve({ routes: [route({ alsoToldBy: 'acme-gate' })] });
    let body: Record<string, unknown> = {};
    server.use(
      http.put('*/api/v1/approval-notice-routes/ch1', async ({ request }) => {
        body = (await request.json()) as Record<string, unknown>;
        return HttpResponse.json(route());
      }),
    );
    show();
    expect(await screen.findByText('Probably told twice')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Change what on-call is told' }));
    await userEvent.click(await screen.findByRole('checkbox', { name: /Stay silent while acme-gate decides/ }));
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(body.standsAsideFor).toBe('acme-gate'));
  });

  it('is held for a second person as a normal end', async () => {
    server.use(
      http.put('*/api/v1/approval-notice-routes/ch1', () =>
        HttpResponse.json(
          { heldOperation: { id: 'r1', summary: 'Change what is told', expiresAt: '2099-01-01T00:00:00Z', link: '' } },
          { status: 202, headers: { 'X-Rahdar-Held-Operation': 'r1' } },
        ),
      ),
    );
    show();
    await userEvent.click(await screen.findByRole('button', { name: 'Change what on-call is told' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Sent for approval')).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('dialog', { name: 'Tell on-call' })).not.toBeInTheDocument());
  });

  it.each([
    ['the pointer', holdButton],
    ['the keyboard', holdByKeyboard],
  ])('stops by holding with %s', async (_, hold) => {
    let deleted = false;
    server.use(
      http.delete('*/api/v1/approval-notice-routes/ch1', () => {
        deleted = true;
        return new HttpResponse(null, { status: 204 });
      }),
    );
    show();
    await userEvent.click(await screen.findByRole('button', { name: 'Change what on-call is told' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Stop telling it…' }));
    const dialog = await screen.findByRole('dialog', { name: 'Stop telling on-call?' });
    await hold(within(dialog).getByRole('button', { name: 'Stop telling on-call' }));
    await waitFor(() => expect(deleted).toBe(true));
  });

  it('is disabled with the reason for a reader', async () => {
    serve({ permissions: ['alert:read'] });
    show();
    const change = await screen.findByRole('button', { name: 'Change what on-call is told' });
    await waitFor(() => expect(change).toBeDisabled());
    expect(screen.getByText(/needs the alert:write permission/)).toBeInTheDocument();
  });
});

describe('the words', () => {
  const told = (over: Partial<NoticeRoute>, enabled = true) =>
    stateOf({ channel: { id: 'ch1', name: 'on-call', kind: 'SLACK', enabled }, route: route(over) });

  it('say why a channel is silent', () => {
    expect(told({}).word).toBe('Told');
    expect(told({}, false).word).toBe('Channel is off');
    expect(told({ state: 'WAITING', standsAsideFor: 'acme-gate' }).more).toBe('Starts once acme-gate is disabled.');
    expect(told({ state: 'STANDS_ASIDE', standsAsideFor: 'acme-gate' }).word).toBe('Silent');
    expect(told({ state: 'PLUGIN_NOT_RUNNING', standsAsideFor: 'acme-gate' }).tone).toBe('warning');
  });

  it('count what does not fit', () => {
    expect(eventsText(['APPROVED', 'REQUESTED'])).toBe('Waits for a decision, is approved');
    expect(eventsText(['REQUESTED', 'APPROVED', 'REJECTED', 'FAILED'])).toBe('Waits for a decision and 3 more');
    expect(eventsText(EVENTS.map(({ value }) => value))).toBe('Changes in any way');
  });

  it('put channels that are told something first', () => {
    const channels = [channel({ id: 'a', name: 'a' }), channel()] as never;
    expect(toldRows(channels, [route()]).map((row) => row.channel.name)).toEqual(['on-call', 'a']);
  });
});

describe('what goes unheard', () => {
  it.each([
    ['nothing with a route without limits', [route()], null],
    ['everything when none tells of new requests', [route({ events: ['FAILED'] })], 'every'],
    ['everything when that channel is off', [route({ channelEnabled: false })], 'every'],
    ['requests for the installation when all are limited', [route({ clusterIds: ['c'] })], 'installation'],
    ['nothing that a plugin tells', [route({ events: ['FAILED'], state: 'STANDS_ASIDE', standsAsideFor: 'g' })], null],
  ])('is %s', (_, routes, expected) => {
    expect(unheard(routes as NoticeRoute[])).toBe(expected);
  });
});
