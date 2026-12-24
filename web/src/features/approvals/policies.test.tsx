import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { notifications } from '@mantine/notifications';

import { cursorPaged, paged } from '../../kernel/api/paging.ts';
import type { GateStatus } from '../../kernel/approvals/api.ts';
import { holding } from '../../test/access.ts';
import { holdButton, holdByKeyboard } from '../../test/hold.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import type { PendingChange, Policy } from './api.ts';
import { OTHER_ID, pendingChange, plan, policy, POLICY_ID, PRODUCTION, REQUEST_ID, TYPES } from './fixtures.ts';

const LIST = '/admin?tab=approvals';
const ALL = ['approval:manage', 'user:admin', 'cluster:read', 'environment:read'];

const GATE: GateStatus = {
  armed: true,
  providerId: 'builtin',
  attached: true,
  breakGlass: false,
  enforcing: true,
  approvers: 3,
  quorate: true,
  ungatedReplicas: 0,
};
const OFF: GateStatus = {
  ...GATE,
  armed: false,
  providerId: null,
  enforcing: false,
  approvers: 0,
  quorate: false,
  policyApprovers: 3,
};

function problem(slug: string, status: number, detail: string, more: object = {}) {
  return HttpResponse.json(
    { type: `https://rahdar.dev/problems/${slug}`, title: slug, status, detail, ...more },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  );
}

/** The answer to a change that a second person has to approve. */
const held = (summary: string) =>
  HttpResponse.json(
    { heldOperation: { id: REQUEST_ID, summary, expiresAt: '2099-01-01T00:00:00Z', link: '' } },
    { status: 202, headers: { 'X-Rahdar-Held-Operation': REQUEST_ID } },
  );

/** Previews as the server gives them: a policy without a name is refused before anything else is looked at. */
const previews = (answer: () => ReturnType<typeof problem>) =>
  http.post('*/api/v1/operations/types/:type/preview', async ({ request }) => {
    const { input } = (await request.json()) as { input: { policy?: { name: string } } };
    if (input.policy?.name.trim() === '') return problem('validation', 400, 'One or more fields are invalid.');
    return answer();
  });

/** What the plugin that decides would leave behind: its policies, or nothing. */
const handsOver = (handedOverAt: string | null) =>
  http.get('*/api/v1/admin/plugins/:id/removal', () =>
    HttpResponse.json({
      approvals: {
        handedOverAt,
        policies: handedOverAt ? [{ id: 'p1', name: 'Purges', version: 1, says: 'purges' }] : [],
        given: [],
        noticeRoutes: [],
      },
    }),
  );

function serve({
  policies = [],
  pending = [],
  gate = GATE,
  permissions = ALL,
}: { policies?: Policy[]; pending?: PendingChange[]; gate?: GateStatus; permissions?: string[] } = {}) {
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
    http.get('*/api/v1/gate/status', () => HttpResponse.json(gate)),
    handsOver(null),
    http.get('*/api/v1/gate/operations', () =>
      HttpResponse.json({ items: TYPES.map((type) => ({ type, version: 1, mode: 'ON_APPROVAL' })) }),
    ),
    http.get('*/api/v1/environments', () =>
      HttpResponse.json(paged([{ id: PRODUCTION, name: 'production', colour: null, sortOrder: 1 }])),
    ),
    http.get('*/api/v1/clusters', () => HttpResponse.json(paged([]))),
    http.get('*/api/v1/alerts/firing/counts', () => HttpResponse.json(paged([]))),
    http.get('*/api/v1/approval-policies', () => HttpResponse.json(cursorPaged(policies))),
    http.get('*/api/v1/approval-policies/pending', () => HttpResponse.json(paged(pending))),
    http.get('*/api/v1/approval-policies/:id/versions', ({ params }) => {
      const versions = policies.filter((version) => version.id === params.id);
      return versions.length > 0 ? HttpResponse.json(cursorPaged(versions)) : problem('not-found', 404, 'Gone.');
    }),
    previews(() => HttpResponse.json(plan())),
  );
}

/** Answers every preview with one refusal. */
const refusePreviews = (slug: string, detail: string) => server.use(previews(() => problem(slug, 409, detail)));

beforeEach(() => serve());
afterEach(() => act(() => notifications.clean()));

describe('the Approvals section', () => {
  it('says that changes wait, who can approve, and what each policy holds', async () => {
    serve({ policies: [policy({ minCount: 1000 })] });
    renderAppAt(LIST);

    const table = await screen.findByRole('table', { name: 'Approval policies' });
    const row = await within(table).findByRole('row', { name: /Destructive changes in production/ });
    expect(row).toHaveTextContent('Destructive changes');
    await waitFor(() => expect(within(row).getByText('production')).toBeInTheDocument());
    expect(row).toHaveTextContent('From 1,000 messages');
    expect(within(row).getByRole('link')).toHaveAttribute('href', `/admin/approvals/${POLICY_ID}`);
    expect(screen.getByText(/Some changes need a second person/)).toHaveTextContent(
      '3 people can approve on every cluster.',
    );
    expect(screen.getByRole('link', { name: 'New policy' })).toHaveAttribute('href', '/admin/approvals/new');
  });

  it('starts with ready-made policies while there is none', async () => {
    serve({ gate: OFF });
    renderAppAt(LIST);

    expect(await screen.findByText(/No change needs a second person/)).toBeInTheDocument();
    expect(screen.getByText('3 people could approve.')).toBeInTheDocument();
    const starts = screen.getByRole('list', { name: 'Policies to start from' });
    expect(within(starts).getAllByRole('link')).toHaveLength(3);
    expect(within(starts).getByRole('link', { name: /Everything destructive in production/ })).toHaveAttribute(
      'href',
      '/admin/approvals/new?from=destructive',
    );
    expect(screen.queryByRole('table', { name: 'Approval policies' })).not.toBeInTheDocument();
  });

  it('says that a second approver is missing before anybody writes a policy, and where to add one', async () => {
    serve({ gate: OFF });
    refusePreviews('approver-quorum', 'A policy needs at least 2 people who may approve, and 1 person may.');
    renderAppAt(LIST);

    expect(await screen.findByText('More people have to be able to approve')).toBeInTheDocument();
    expect(screen.getByText(/1 person may/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open users' })).toHaveAttribute('href', '/admin?tab=users');
  });

  it('says that an older release still runs, and checks again when asked', async () => {
    serve({ gate: OFF });
    let asked = 0;
    server.use(
      http.post('*/api/v1/operations/types/:type/preview', () => {
        asked += 1;
        return asked === 1
          ? problem('approval-releases-differ', 409, 'An older release still runs (2026.11.2 on node-b).')
          : HttpResponse.json(plan({ outcome: 'RUN' }));
      }),
    );
    renderAppAt(LIST);

    expect(await screen.findByText(/2026\.11\.2 on node-b/)).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Check again' }));
    await waitFor(() => expect(screen.queryByText(/2026\.11\.2 on node-b/)).not.toBeInTheDocument());
    expect(screen.getByText(/No change needs a second person/)).toBeInTheDocument();
  });

  it('says that a plugin decides and offers no policy to create', async () => {
    serve({ gate: { ...GATE, providerId: 'acme-gate' } });
    renderAppAt(LIST);

    expect(await screen.findByText('The plugin acme-gate decides')).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'New policy' })).not.toBeInTheDocument();
    expect(screen.queryByRole('list', { name: 'Policies to start from' })).not.toBeInTheDocument();
    expect(screen.queryByText(/Its own policies decide here/)).not.toBeInTheDocument();
  });

  it('says that the policies of the plugin can move here, with the way to it', async () => {
    serve({ gate: { ...GATE, providerId: 'acme-gate' } });
    server.use(handsOver('2026-12-01T00:00:00Z'));
    renderAppAt(LIST);

    expect(await screen.findByText(/Its own policies decide here once you disable it/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open plugin' })).toHaveAttribute(
      'href',
      '/admin?tab=plugins&plugin=acme-gate',
    );
  });

  it('does not ask about the plugin for somebody who may not read plugins', async () => {
    serve({ gate: { ...GATE, providerId: 'acme-gate' }, permissions: ['approval:manage', 'role:manage'] });
    let asked = false;
    server.use(
      http.get('*/api/v1/admin/plugins/:id/removal', () => {
        asked = true;
        return problem('forbidden', 403, 'No.');
      }),
    );
    renderAppAt('/admin/approvals/new');

    expect(await screen.findByText('The plugin acme-gate decides')).toBeInTheDocument();
    expect(asked).toBe(false);
  });

  it('keeps New policy visible and disabled without the permission, with the reason', async () => {
    serve({ permissions: ['user:admin'], policies: [policy()] });
    renderAppAt(LIST);

    expect(await screen.findByText('You cannot see the policies')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'New policy' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Why creating a policy is unavailable' })).toBeInTheDocument();
    expect(screen.queryByRole('table', { name: 'Approval policies' })).not.toBeInTheDocument();
  });

  it('shows a failed read as an error, not as no policies', async () => {
    server.use(http.get('*/api/v1/approval-policies', () => problem('internal', 500, 'The database is away.')));
    renderAppAt(LIST);

    expect(await screen.findByRole('alert')).toHaveTextContent('The database is away.');
    expect(screen.queryByText(/No change needs a second person/)).not.toBeInTheDocument();
  });

  it('shows the policies although the waiting changes cannot be read, and says so', async () => {
    serve({ policies: [policy()] });
    server.use(http.get('*/api/v1/approval-policies/pending', () => problem('internal', 500, 'No.')));
    renderAppAt(LIST);

    expect(await screen.findByText('Waiting changes could not be read')).toBeInTheDocument();
    expect(await screen.findByRole('link', { name: 'Destructive changes in production' })).toBeInTheDocument();
  });

  it('lists what waits: a new policy by itself, a change on its policy', async () => {
    const created = pendingChange({
      requestId: 'r-new',
      type: 'approval-policy.create',
      policyId: null,
      summary: 'Create approval policy "Access changes"',
    });
    serve({ policies: [policy()], pending: [created, pendingChange({ type: 'approval-policy.delete' })] });
    renderAppAt(LIST);

    const list = await screen.findByRole('list', { name: 'New policies waiting for a second person' });
    expect(within(list).getByRole('link', { name: /Create approval policy "Access changes"/ })).toHaveAttribute(
      'href',
      '/operations/r-new',
    );
    expect(await screen.findByRole('link', { name: 'Deletion waits' })).toHaveAttribute(
      'href',
      `/operations/${REQUEST_ID}`,
    );
  });

  it('warns about an instance that runs changes without approval', async () => {
    serve({ policies: [policy()], gate: { ...GATE, ungatedReplicas: 1 } });
    renderAppAt(LIST);

    expect(await screen.findByText('1 instance runs changes without approval')).toBeInTheDocument();
  });

  it('is where the address above a policy leads', async () => {
    const { router } = renderAppAt('/admin/approvals');
    await waitFor(() => expect(router.state.location.pathname).toBe('/admin'));
    expect(router.state.location.search).toEqual({ tab: 'approvals' });
  });
});

describe('a new policy', () => {
  it('starts from a ready-made one and says what saving the first does', async () => {
    serve({ gate: OFF });
    server.use(
      http.post('*/api/v1/operations/types/:type/preview', () =>
        HttpResponse.json(
          plan({ outcome: 'RUN', effect: { count: 1, unit: 'policies', detail: 'This is the first policy.' } }),
        ),
      ),
    );
    renderAppAt('/admin/approvals/new?from=destructive');

    expect(await screen.findByRole('checkbox', { name: 'Destructive changes' })).toBeChecked();
    expect(screen.getByText('Always held once a policy exists. Choose it to ask for more.')).toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: 'From this many messages' })).toHaveAccessibleDescription(/bulk runs/);
    expect(screen.getByRole('textbox', { name: 'Name' })).toHaveValue('Destructive changes in production');
    const verdict = screen.getByRole('status', { name: 'When you save' });
    await waitFor(() => expect(verdict).toHaveTextContent('It takes effect at once.'));
    expect(verdict).toHaveTextContent('This is the first policy.');
  });

  it('names itself after what it covers, and is sent in the words of the API', async () => {
    const sent: unknown[] = [];
    server.use(
      http.post('*/api/v1/approval-policies', async ({ request }) => {
        sent.push(await request.json());
        return HttpResponse.json(policy({ id: OTHER_ID, name: 'Access changes' }), { status: 201 });
      }),
    );
    const { router } = renderAppAt('/admin/approvals/new');
    const user = userEvent.setup();

    await user.click(await screen.findByRole('checkbox', { name: 'Access changes' }));
    expect(screen.getByRole('textbox', { name: 'Name' })).toHaveValue('Access changes');
    await user.clear(screen.getByRole('textbox', { name: 'Waits at most' }));
    await user.type(screen.getByRole('textbox', { name: 'Waits at most' }), '2');
    await user.click(screen.getByRole('button', { name: 'Create policy' }));

    await waitFor(() => expect(sent).toHaveLength(1));
    expect(sent[0]).toEqual({
      name: 'Access changes',
      types: [],
      traits: ['ACCESS_CONTROL'],
      environmentIds: [],
      clusterIds: [],
      minCount: 0,
      ttlSeconds: 172_800,
      tolerancePct: 10,
      mfaRequired: false,
    });
    await waitFor(() => expect(router.state.location.pathname).toBe(`/admin/approvals/${OTHER_ID}`));
  });

  it('asks for a kind of change, at the first box', async () => {
    renderAppAt('/admin/approvals/new');
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Create policy' }));
    expect(await screen.findByText('Choose at least one kind of change.')).toBeInTheDocument();
    expect(screen.getByRole('checkbox', { name: 'Destructive changes' })).toHaveFocus();
  });

  it('finds an action by what it does, without its type', async () => {
    renderAppAt('/admin/approvals/new');
    const user = userEvent.setup();

    await user.click(await screen.findByRole('radio', { name: 'Single actions' }));
    await user.type(screen.getByRole('combobox', { name: 'Actions' }), 'purge');
    await user.click(await screen.findByRole('option', { name: 'Purge a queue or subscription' }));
    expect(screen.getByRole('textbox', { name: 'Name' })).toHaveValue('Purge a queue or subscription');
  });

  it('treats being held as a normal end, and goes back to the list', async () => {
    server.use(http.post('*/api/v1/approval-policies', () => held('Create approval policy "Access changes"')));
    const { router } = renderAppAt('/admin/approvals/new?from=access');
    const user = userEvent.setup();

    const verdict = await screen.findByRole('status', { name: 'When you save' });
    await waitFor(() => expect(verdict).toHaveTextContent('A second person must approve this first.'));
    await user.click(screen.getByRole('button', { name: 'Create policy' }));
    await waitFor(() => expect(router.state.location.pathname).toBe('/admin'));
    expect(screen.queryByRole('dialog', { name: 'Discard changes?' })).not.toBeInTheDocument();
  });

  it('puts what the server refuses beside its field', async () => {
    server.use(
      http.post('*/api/v1/approval-policies', () =>
        problem('validation', 422, 'One or more fields are invalid.', {
          errors: [{ field: 'mfaRequired', message: 'At least 2 people need a second factor here, and 1 has one.' }],
        }),
      ),
    );
    renderAppAt('/admin/approvals/new?from=access');
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Create policy' }));
    expect(await screen.findByText(/At least 2 people need a second factor/)).toBeInTheDocument();
  });

  it('asks before leaving loses what was written', async () => {
    const { router } = renderAppAt('/admin/approvals/new');
    const user = userEvent.setup();

    await user.click(await screen.findByRole('checkbox', { name: 'Settings changes' }));
    await user.click(screen.getByRole('button', { name: 'Cancel' }));
    const dialog = await screen.findByRole('dialog', { name: 'Discard changes?' });
    await user.click(within(dialog).getByRole('button', { name: 'Stay' }));
    expect(router.state.location.pathname).toBe('/admin/approvals/new');

    await user.click(screen.getByRole('button', { name: 'Cancel' }));
    await user.click(
      within(await screen.findByRole('dialog', { name: 'Discard changes?' })).getByRole('button', {
        name: 'Discard and leave',
      }),
    );
    await waitFor(() => expect(router.state.location.pathname).toBe('/admin'));
  });

  it('is not offered while a plugin decides', async () => {
    serve({ gate: { ...GATE, providerId: 'acme-gate' } });
    renderAppAt('/admin/approvals/new');

    expect(await screen.findByText('The plugin acme-gate decides')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Create policy' })).not.toBeInTheDocument();
  });
});

describe('changing a policy', () => {
  it('sends the version it was read at, and says what changes', async () => {
    serve({ policies: [policy({ version: 4 })] });
    const sent: unknown[] = [];
    server.use(
      http.put(`*/api/v1/approval-policies/${POLICY_ID}`, async ({ request }) => {
        sent.push(await request.json());
        return held('Change approval policy "Destructive changes in production"');
      }),
    );
    const { router } = renderAppAt(`/admin/approvals/${POLICY_ID}/edit`);
    const user = userEvent.setup();

    expect(await screen.findByRole('button', { name: 'Save policy' })).toBeDisabled();
    expect(screen.getByText('Nothing is changed yet.')).toBeInTheDocument();
    await user.click(screen.getByRole('switch', { name: /^Approving needs a second factor/ }));
    expect(await screen.findByText('Was: Not required')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Save policy' }));

    await waitFor(() => expect(sent).toHaveLength(1));
    expect(sent[0]).toMatchObject({ baseVersion: 4, policy: { mfaRequired: true, traits: ['DESTRUCTIVE'] } });
    await waitFor(() => expect(router.state.location.pathname).toBe(`/admin/approvals/${POLICY_ID}`));
  });

  it('offers the version somebody else saved instead of writing over it', async () => {
    const versions = [policy({ version: 1 })];
    serve({ policies: versions });
    server.use(
      http.put(`*/api/v1/approval-policies/${POLICY_ID}`, () => {
        versions.unshift(policy({ version: 2, changedBy: 'bob', minCount: 500 }));
        return problem('stale-preview', 412, 'What this changes was changed in the meantime.');
      }),
    );
    renderAppAt(`/admin/approvals/${POLICY_ID}/edit`);
    const user = userEvent.setup();

    await user.click(await screen.findByRole('switch', { name: /^Approving needs a second factor/ }));
    await user.click(screen.getByRole('button', { name: 'Save policy' }));
    expect(await screen.findByText('Somebody changed this policy')).toBeInTheDocument();
    await user.click(await screen.findByRole('button', { name: 'Load version 2' }));
    await waitFor(() => expect(screen.getByRole('textbox', { name: 'From this many messages' })).toHaveValue('500'));
    expect(screen.getByRole('switch', { name: /^Approving needs a second factor/ })).not.toBeChecked();
  });
});

describe('a policy’s page', () => {
  const VERSIONS = [
    policy({ version: 3, mfaRequired: true, ttlSeconds: 3600 }),
    policy({ version: 2, ttlSeconds: 3600 }),
    policy({ version: 1 }),
  ];

  it('says what it holds, what each version changed, and compares two', async () => {
    serve({ policies: VERSIONS });
    const { router } = renderAppAt(`/admin/approvals/${POLICY_ID}`);
    const user = userEvent.setup();

    expect(
      await screen.findByRole('heading', { level: 1, name: 'Destructive changes in production' }),
    ).toBeInTheDocument();
    const history = screen.getByRole('table', { name: 'Versions' });
    expect(within(history).getByRole('row', { name: /^3/ })).toHaveTextContent('Second factor');
    expect(within(history).getByRole('row', { name: /^2/ })).toHaveTextContent('Waits at most');
    expect(within(history).getByRole('row', { name: /^1/ })).toHaveTextContent('Created');
    expect(screen.getByText('1 field differs.')).toBeInTheDocument();

    await user.click(screen.getByRole('combobox', { name: 'From' }));
    await user.click(await screen.findByRole('option', { name: 'Version 1' }));
    expect(await screen.findByText('2 fields differ.')).toBeInTheDocument();
    expect(router.state.location.search).toEqual({ before: 1, after: 3 });
  });

  it('keeps the history of a deleted one, with nothing left to change', async () => {
    serve({ policies: [policy({ version: 2, deleted: true }), policy({ version: 1 })] });
    renderAppAt(`/admin/approvals/${POLICY_ID}`);

    expect(await screen.findByRole('heading', { level: 2, name: 'What it did' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Edit' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Delete…' })).not.toBeInTheDocument();
  });

  it('says that its change waits', async () => {
    serve({ policies: [policy()], pending: [pendingChange()] });
    renderAppAt(`/admin/approvals/${POLICY_ID}`);

    expect(await screen.findByText('A change waits for a second person')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'View request' })).toHaveAttribute('href', `/operations/${REQUEST_ID}`);
  });

  it('says when there is no such policy', async () => {
    renderAppAt('/admin/approvals/none');
    expect(await screen.findByText('There is no such policy')).toBeInTheDocument();
  });
});

describe('deleting a policy', () => {
  const remove = (answer: () => Response) => {
    const seen: (string | null)[] = [];
    server.use(
      http.delete(`*/api/v1/approval-policies/${POLICY_ID}`, ({ request }) => {
        seen.push(new URL(request.url).searchParams.get('baseVersion'));
        return answer() as never;
      }),
    );
    return seen;
  };

  it('says what the last one takes with it, and asks for it by holding', async () => {
    serve({ policies: [policy({ version: 2 })] });
    server.use(
      http.post('*/api/v1/operations/types/:type/preview', () => HttpResponse.json(plan({ cancelsRequests: 2 }))),
    );
    const seen = remove(() => held('Delete approval policy'));
    renderAppAt(`/admin/approvals/${POLICY_ID}`);
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Delete…' }));
    const dialog = await screen.findByRole('dialog', { name: 'Delete Destructive changes in production?' });
    const button = await within(dialog).findByRole('button', {
      name: 'Ask to turn approvals off and cancel 2 open requests',
    });
    expect(dialog).toHaveTextContent('no change needs a second person any more. 2 open requests are cancelled.');
    expect(dialog).toHaveTextContent('A second person must approve the deletion first.');

    await user.click(button);
    expect(seen).toEqual([]);
    await holdButton(button);
    await waitFor(() => expect(seen).toEqual(['2']));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  });

  it('cannot be confirmed while what it takes with it is unknown', async () => {
    serve({ policies: [policy()] });
    refusePreviews('internal', 'The requests could not be counted.');
    renderAppAt(`/admin/approvals/${POLICY_ID}`);

    await userEvent.click(await screen.findByRole('button', { name: 'Delete…' }));
    expect(await screen.findByText('The requests could not be counted.')).toBeInTheDocument();
    expect(screen.getByText('What this takes with it is not known yet.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Delete policy' })).toBeDisabled();
  });

  it('leaves approvals on when another policy stays, and is done from the keyboard alone', async () => {
    serve({ policies: [policy(), policy({ id: OTHER_ID, name: 'Access changes' })] });
    server.use(http.post('*/api/v1/operations/types/:type/preview', () => HttpResponse.json(plan({ outcome: 'RUN' }))));
    const seen = remove(() => new HttpResponse(null, { status: 204 }));
    const { router } = renderAppAt(`/admin/approvals/${POLICY_ID}`);
    const user = userEvent.setup();

    const open = await screen.findByRole('button', { name: 'Delete…' });
    open.focus();
    await user.keyboard('{Enter}');
    const dialog = await screen.findByRole('dialog');
    const button = await within(dialog).findByRole('button', { name: 'Delete policy' });
    await waitFor(() => expect(button).toBeEnabled());
    expect(dialog).not.toHaveTextContent('last policy');
    // Focus starts where nothing is lost.
    await waitFor(() => expect(within(dialog).getByRole('button', { name: 'Cancel' })).toHaveFocus());

    await holdByKeyboard(button);
    await waitFor(() => expect(seen).toEqual(['1']));
    await waitFor(() => expect(router.state.location.pathname).toBe('/admin'));
    expect(router.state.location.search).toEqual({ tab: 'approvals' });
  });

  it('cannot be asked for when nobody else could approve it', async () => {
    serve({ policies: [policy()] });
    server.use(
      http.post('*/api/v1/operations/types/:type/preview', () =>
        HttpResponse.json(plan({ outcome: 'DENY', reason: 'Nobody else may approve this.', cancelsRequests: 0 })),
      ),
    );
    renderAppAt(`/admin/approvals/${POLICY_ID}`);

    await userEvent.click(await screen.findByRole('button', { name: 'Delete…' }));
    expect(await screen.findByText('Nobody else may approve this.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Turn approvals off' })).toBeDisabled();
  });
});
