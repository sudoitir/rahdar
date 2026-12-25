import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { notifications } from '@mantine/notifications';

import { cursorPaged, paged } from '../../kernel/api/paging.ts';
import { holding } from '../../test/access.ts';
import { holdButton, holdByKeyboard } from '../../test/hold.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import type { ImportResult } from './api.ts';
import { plan, policy, REQUEST_ID } from './fixtures.ts';

const LIST = '/admin?tab=approvals';
const PAGE = '/admin/approvals/import';
const ALL = ['approval:manage', 'user:admin', 'alert:write', 'cluster:read', 'environment:read'];
const download = vi.hoisted(() => vi.fn());
vi.mock('../../ui/download.ts', () => ({ download }));

const FILE = { format: 'approval-policies', formatVersion: 1, policies: [], managePermission: 'acme-gate:manage' };
const jsonFile = (content: unknown = FILE) =>
  new File([typeof content === 'string' ? content : JSON.stringify(content)], 'policies.json', {
    type: 'application/json',
  });

type Row = ImportResult['policies'][number];
const row = (over: Partial<Row> = {}): Row => ({
  id: 'p1',
  name: 'Purges in production',
  version: 1,
  outcome: 'NEW',
  versionsAdded: 1,
  reason: null,
  ...over,
});
const LEFT_OUT = row({ id: 'p2', name: 'Night changes', outcome: 'LEFT_OUT', reason: 'Version 2: it holds nothing.' });

function answer(over: Partial<ImportResult> = {}): ImportResult {
  return { staged: false, stored: false, policies: [row()], grants: [], notificationRoutes: [], ...over };
}

const problem = (slug: string, status: number, detail: string) =>
  HttpResponse.json(
    { type: `https://rahdar.dev/problems/${slug}`, title: slug, status, detail },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  );

function serve({
  plugin,
  permissions = ALL,
  enforcing = true,
  breakGlass = false,
}: { plugin?: string; permissions?: string[]; enforcing?: boolean; breakGlass?: boolean } = {}) {
  server.use(
    holding(...permissions),
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u-alice',
        username: 'alice',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions }],
      }),
    ),
    http.get('*/api/v1/gate/status', () =>
      HttpResponse.json({
        armed: enforcing,
        providerId: enforcing ? (plugin ?? 'builtin') : null,
        attached: true,
        breakGlass,
        enforcing,
        approvers: 3,
        quorate: true,
        ungatedReplicas: 0,
      }),
    ),
    http.get('*/api/v1/gate/operations', () => HttpResponse.json({ items: [] })),
    http.get('*/api/v1/environments', () => HttpResponse.json(paged([]))),
    http.get('*/api/v1/clusters', () => HttpResponse.json(paged([]))),
    http.get('*/api/v1/alerts/firing/counts', () => HttpResponse.json(paged([]))),
    http.get('*/api/v1/approval-policies', () => HttpResponse.json(cursorPaged([policy()]))),
    http.get('*/api/v1/approval-policies/pending', () => HttpResponse.json(paged([]))),
    http.get('*/api/v1/admin/plugins/:id/removal', () => HttpResponse.json({ approvals: null })),
    http.post('*/api/v1/operations/types/:type/preview', () => HttpResponse.json(plan())),
  );
}

/** Answers the dry run with `preview`, and the import itself with `done`; returns what was sent to import. */
function imports(preview: ImportResult, done: () => Response = () => HttpResponse.json({ ...preview, stored: true })) {
  const sent: Record<string, unknown>[] = [];
  server.use(
    http.post('*/api/v1/approval-policies/import', async ({ request }) => {
      if (new URL(request.url).searchParams.get('dryRun') === 'true') return HttpResponse.json(preview);
      sent.push((await request.json()) as Record<string, unknown>);
      return done();
    }),
  );
  return sent;
}

async function choose(file = jsonFile()) {
  await screen.findByRole('button', { name: /^Choose/ });
  const input = document.querySelector<HTMLInputElement>('input[type=file]')!;
  fireEvent.change(input, { target: { files: [file] } });
}

const toast = vi.spyOn(notifications, 'show');

beforeEach(() => serve());
afterEach(() => {
  download.mockClear();
  toast.mockClear();
  act(() => notifications.clean());
});

describe('importing policies', () => {
  it('shows what happens to each policy first, then imports the file as it is and returns to the list', async () => {
    const sent = imports(answer({ policies: [row(), row({ id: 'p3', name: 'Moves', outcome: 'UNCHANGED' })] }));
    renderAppAt(PAGE);
    await choose();

    const table = await screen.findByRole('table', { name: 'Policies in the file' });
    expect(within(table).getByRole('row', { name: /Purges in production/ })).toHaveTextContent('Added');
    expect(within(table).getByRole('row', { name: /Moves/ })).toHaveTextContent('Already here');
    expect(screen.getByText('A second person must approve the import.')).toBeInTheDocument();
    expect(sent).toHaveLength(0);

    await userEvent.click(screen.getByRole('button', { name: 'Import 1 policy' }));
    expect(await screen.findByRole('table', { name: 'Approval policies' })).toBeInTheDocument();
    expect(sent).toEqual([{ file: FILE, leaveOutInvalid: false }]);
  });

  it('is confirmed by holding, by keyboard too, when the file deletes a policy', async () => {
    const file = { ...FILE, policies: [{ id: 'p1', versions: [{ version: 2, deleted: true }] }] };
    const sent = imports(
      answer({ policies: [row({ outcome: 'EXTENDED', version: 2 }), row({ id: 'p3', name: 'Moves' })] }),
    );
    renderAppAt(PAGE);
    await choose(jsonFile(file));

    const button = await screen.findByRole('button', { name: 'Import 1 policy and delete 1' });
    expect(screen.getByRole('row', { name: /Purges in production/ })).toHaveTextContent('Deleted');
    await userEvent.click(button);
    expect(sent).toHaveLength(0);
    await holdByKeyboard(button);
    await waitFor(() => expect(sent).toHaveLength(1));
  });

  it('is held for a second person as a normal end', async () => {
    imports(answer(), () =>
      HttpResponse.json(
        { heldOperation: { id: REQUEST_ID, summary: 'Import 1 policy', expiresAt: '2099-01-01T00:00:00Z', link: '' } },
        { status: 202, headers: { 'X-Rahdar-Held-Operation': REQUEST_ID } },
      ),
    );
    renderAppAt(PAGE);
    await choose();
    await userEvent.click(await screen.findByRole('button', { name: 'Import 1 policy' }));

    await waitFor(() => expect(toast).toHaveBeenCalledWith(expect.objectContaining({ title: 'Sent for approval' })));
    expect(await screen.findByRole('table', { name: 'Approval policies' })).toBeInTheDocument();
  });

  it('leaves out what cannot be taken only when somebody says so', async () => {
    const sent = imports(answer({ policies: [row(), LEFT_OUT] }));
    renderAppAt(PAGE);
    await choose();

    const table = await screen.findByRole('table', { name: 'Policies in the file' });
    expect(within(table).getAllByRole('row')[1]).toHaveTextContent(
      'Night changesCannot be takenVersion 2: it holds nothing.',
    );
    await userEvent.click(screen.getByRole('button', { name: 'Import 1 policy' }));
    expect(screen.getByText(/Tick this, or correct the file/)).toBeInTheDocument();
    expect(sent).toHaveLength(0);

    await userEvent.click(screen.getByRole('checkbox', { name: 'Leave out the policy that cannot be taken' }));
    await userEvent.click(screen.getByRole('button', { name: 'Import 1 policy' }));
    await waitFor(() => expect(sent).toEqual([{ file: FILE, leaveOutInvalid: true }]));
  });

  it('names roles and channels, and that all of it waits, while a plugin decides', async () => {
    serve({ plugin: 'acme-gate' });
    imports(
      answer({
        staged: true,
        grants: [
          {
            roleId: 'r1',
            role: 'On call',
            heldPermission: 'acme-gate:decide',
            permission: 'approval:decide',
            users: 4,
          },
        ],
        notificationRoutes: [
          { channelId: 'c1', channel: 'ops', outcome: 'NEW', reason: null },
          { channelId: 'c2', channel: null, outcome: 'LEFT_OUT', reason: 'There is no such channel.' },
        ],
      }),
    );
    renderAppAt(PAGE);

    expect(await screen.findByText(/takes over once you disable the plugin/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open plugin' })).toHaveAttribute(
      'href',
      '/admin?tab=plugins&plugin=acme-gate',
    );
    await choose();
    const roles = await screen.findByRole('table', { name: 'Roles that get a permission' });
    expect(within(roles).getByRole('row', { name: /On call/ })).toHaveTextContent('approval:decide');
    const channels = screen.getByRole('table', { name: 'Channels in the file' });
    expect(within(channels).getByRole('row', { name: /ops/ })).toHaveTextContent('Told about requests');
    expect(channels).toHaveTextContent('There is no such channel.');
  });

  it('says one reason once when no channel is taken', async () => {
    const left = { channel: null, outcome: 'LEFT_OUT' as const, reason: 'No plugin decides now.' };
    imports(
      answer({
        notificationRoutes: [
          { channelId: 'c1', ...left },
          { channelId: 'c2', ...left },
        ],
      }),
    );
    renderAppAt(PAGE);
    await choose();

    expect(await screen.findByText('None is taken. No plugin decides now.')).toBeInTheDocument();
    expect(screen.queryByRole('table', { name: 'Channels in the file' })).not.toBeInTheDocument();
  });

  it('is disabled with the reason for somebody who may not change roles', async () => {
    serve({ plugin: 'acme-gate', permissions: ['approval:manage'] });
    imports(
      answer({
        grants: [
          {
            roleId: 'r1',
            role: 'On call',
            heldPermission: 'acme-gate:decide',
            permission: 'approval:decide',
            users: 4,
          },
        ],
      }),
    );
    renderAppAt(PAGE);
    await choose();

    expect(await screen.findByText(/It changes what roles hold, which needs user:admin/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Import 1 policy' })).toBeDisabled();
  });

  it('offers nothing to import when everything is here', async () => {
    imports(answer({ policies: [row({ outcome: 'UNCHANGED' })] }));
    renderAppAt(PAGE);
    await choose();

    expect(await screen.findByText('Everything in this file is here already.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^Import/ })).not.toBeInTheDocument();
  });

  it.each([true, false])(
    'says that nothing is held while break-glass is on, with policies here: %s',
    async (enforcing) => {
      serve({ enforcing, breakGlass: true });
      imports(answer());
      renderAppAt(PAGE);
      await choose();
      expect(
        await screen.findByText('It is imported at once. Policies hold nothing while break-glass is on.'),
      ).toBeInTheDocument();
      expect(screen.queryByText(/second person/)).not.toBeInTheDocument();
    },
  );

  it('says what is missing when the server refuses, with the page that fixes it', async () => {
    serve({ enforcing: false });
    imports(answer(), () => problem('approver-quorum', 409, 'A policy needs at least 2 people who may approve.'));
    renderAppAt(PAGE);
    await choose();
    expect(await screen.findByText(/These are the first policies/)).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Import 1 policy' }));

    expect(await screen.findByText('More people have to be able to approve')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open users' })).toBeInTheDocument();
  });

  it('says what is wrong with a file that is none, and reads the next one', async () => {
    imports(answer());
    renderAppAt(PAGE);
    await choose(jsonFile('<xml/>'));
    expect(await screen.findByText('This file cannot be read')).toBeInTheDocument();
    await choose();
    expect(await screen.findByRole('table', { name: 'Policies in the file' })).toBeInTheDocument();
    expect(screen.queryByText('This file cannot be read')).not.toBeInTheDocument();
  });
});

describe('exporting policies', () => {
  it('saves the file, and says that the channels are not in it when they may not be seen', async () => {
    server.use(http.get('*/api/v1/approval-policies/export', () => HttpResponse.json(FILE)));
    renderAppAt(LIST);
    await userEvent.click(await screen.findByRole('button', { name: 'Export' }));

    await waitFor(() => expect(download).toHaveBeenCalledOnce());
    expect(JSON.parse(download.mock.calls[0][1] as string)).toEqual(FILE);
    await waitFor(() =>
      expect(toast).toHaveBeenCalledWith(
        expect.objectContaining({ message: 'Exported the policies, without what channels are told' }),
      ),
    );
  });
});

describe('what waits to take over', () => {
  const handedOver = (over: object = {}) =>
    http.get('*/api/v1/admin/plugins/:id/removal', () =>
      HttpResponse.json({
        approvals: {
          handedOverAt: '2026-12-20T09:00:00Z',
          handedOverBy: 'alice',
          policies: [
            { id: policy().id, name: policy().name, version: 1, says: 'of this page' },
            { id: 'p9', name: 'Purges', version: 1, says: 'purges; waits 1 day' },
          ],
          given: [{ roleId: 'r1', role: 'On call', permission: 'approval:decide' }],
          noticeRoutes: [],
          ...over,
        },
      }),
    );

  it.each([
    ['the pointer', holdButton],
    ['the keyboard', holdByKeyboard],
  ])('is listed without what is here already, and is withdrawn by holding with %s', async (_, hold) => {
    serve({ plugin: 'acme-gate' });
    let withdrawn = false;
    server.use(
      handedOver(),
      http.delete('*/api/v1/approval-policies/hand-over', () => {
        withdrawn = true;
        return new HttpResponse(null, { status: 204 });
      }),
    );
    renderAppAt(LIST);

    const list = await screen.findByRole('list', { name: 'Policies waiting to take over' });
    await waitFor(() => expect(within(list).getAllByRole('listitem')).toHaveLength(1));
    expect(list).toHaveTextContent('Purgespurges; waits 1 day');
    expect(screen.getByText(/Then 1 role gets approval permissions/)).toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Withdraw…' }));
    const dialog = await screen.findByRole('dialog', { name: 'Withdraw what waits?' });
    expect(within(dialog).getByText(/1 role loses the approval permissions/)).toBeInTheDocument();
    await hold(within(dialog).getByRole('button', { name: 'Withdraw 1 policy' }));
    await waitFor(() => expect(withdrawn).toBe(true));
  });
});
