import { describe, expect, it } from 'vitest';
import { holdButton } from '../../test/hold.ts';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {
  createMemoryHistory,
  createRootRoute,
  createRoute,
  createRouter,
  Outlet,
  RouterProvider,
} from '@tanstack/react-router';

import { renderWithProviders } from '../../test/render.tsx';
import { CONTRACT, defineFeature, type RahdarFeature } from '../feature.ts';
import { FeatureProvider } from '../FeatureProvider.tsx';
import { server } from '../../test/setup.ts';
import type { HeldDecision, HeldOperationDetail } from './api.ts';
import { ApprovalRequest } from './ApprovalView.tsx';
import { detail, HELD_ID } from './fixtures.ts';

const PATH = `*/api/v1/held-operations/${HELD_ID}`;

function problem(slug: string, status: number, detailText?: string) {
  return HttpResponse.json(
    { type: `https://rahdar/problems/${slug}`, title: slug, status, detail: detailText },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  );
}

function me(authenticatedAt = new Date().toISOString()) {
  return http.get('*/api/v1/auth/me', () =>
    HttpResponse.json({
      id: 'u-bob',
      username: 'bob',
      mustChangePassword: false,
      grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['*'] }],
      reauthentication: { method: 'PASSWORD', startPath: null, authenticatedAt, windowSeconds: 300 },
    }),
  );
}

/** Serves the request; each GET answers the next of `views`, then repeats the last. Counts the GETs. */
function serve(...views: HeldOperationDetail[]) {
  const seen = { gets: 0 };
  server.use(
    me(),
    http.get(PATH, () => {
      const view = views[Math.min(seen.gets, views.length - 1)];
      seen.gets += 1;
      return HttpResponse.json(view);
    }),
  );
  return seen;
}

function renderPage(features?: RahdarFeature[]) {
  const root = createRootRoute({ component: Outlet });
  const list = createRoute({ getParentRoute: () => root, path: 'operations', component: () => null });
  const page = createRoute({
    getParentRoute: () => root,
    path: 'operations/$id',
    component: () => <ApprovalRequest id={HELD_ID} />,
  });
  const router = createRouter({
    routeTree: root.addChildren([list, page]),
    history: createMemoryHistory({ initialEntries: [`/operations/${HELD_ID}`] }),
  });
  const app = <RouterProvider router={router as never} />;
  return renderWithProviders(features ? <FeatureProvider features={features}>{app}</FeatureProvider> : app);
}

describe('ApprovalRequest', () => {
  it('says what it does, who asked, how long there is and who may decide, each once', async () => {
    serve(
      detail({
        effect: {
          count: 1204,
          unit: 'messages',
          detail: '1,204 messages in orders.dlq on prod-eu will be deleted for good. Some nodes did not answer.',
        },
        approvers: { usernames: ['alice.m', 'bob'], more: false },
        clusterName: 'prod-eu',
        environmentName: 'production',
      }),
    );
    renderPage();
    expect(
      await screen.findByRole('heading', { level: 1, name: 'Purge subscription orders.dlq on prod-eu' }),
    ).toBeInTheDocument();
    expect(screen.getByText('Waiting for approval')).toBeInTheDocument();
    // The names inside do not break over two lines, so the sentence is more than one element.
    const sentence = '1,204 messages in orders.dlq on prod-eu will be deleted for good.';
    expect(screen.getByText((_, el) => el?.tagName === 'P' && el.textContent === sentence)).toBeInTheDocument();
    expect(screen.getByText('Some nodes did not answer.')).toBeInTheDocument();
    // The title names both, so no fact does again.
    expect(screen.queryByText('orders.dlq', { exact: true })).not.toBeInTheDocument();
    expect(screen.queryByText('prod-eu', { selector: 'dd, dd *' })).not.toBeInTheDocument();
    expect(screen.queryByText('Affects')).not.toBeInTheDocument();
    expect(screen.getByText('production')).toBeInTheDocument();

    const side = screen.getByRole('complementary', { name: 'Decision' });
    expect(side).toHaveTextContent('alice asked');
    expect(side).toHaveTextContent('Signed in to the console');
    expect(side).toHaveTextContent(/left to decide/);
    expect(side).toHaveTextContent('Held by Two people for destructive changes.');
    await waitFor(() => expect(side).toHaveTextContent('Can decide: you, alice.m.'));
    expect(within(side).getByRole('button', { name: 'Approve…' })).toBeInTheDocument();
    const progress = screen.getByRole('list', { name: 'Progress' });
    expect(within(progress).getByText('Requested')).toBeInTheDocument();
    expect(within(progress).getByText('Waits for a decision').closest('li')).toHaveAttribute('aria-current', 'step');
    expect(screen.queryByRole('button', { name: 'Cancel request' })).not.toBeInTheDocument();
  });

  it('keeps ids, versions and the full history closed until they are asked for', async () => {
    serve(detail());
    renderPage();
    const technical = await screen.findByText('Technical details');
    expect(screen.getByText(HELD_ID)).not.toBeVisible();
    await userEvent.click(technical);
    expect(screen.getByText(HELD_ID)).toBeVisible();
    expect(screen.getByText('subscription.purge v1')).toBeVisible();
    expect(within(screen.getByRole('list', { name: 'History' })).getByText(/Requested by alice/)).toBeVisible();
  });

  it('says how much it reaches when neither the title nor a sentence did', async () => {
    serve(detail());
    renderPage();
    expect(await screen.findByText('1,204 messages')).toBeInTheDocument();
  });

  it('names those who may decide only as far as the server did', async () => {
    serve(detail({ approvers: { usernames: ['carol'], more: false }, canDecide: false }));
    const { unmount } = renderPage();
    expect(await screen.findByText('Only carol can decide it.')).toBeInTheDocument();
    unmount();
    serve(detail({ approvers: { usernames: ['carol', 'dave'], more: true }, canDecide: false }));
    renderPage();
    expect(await screen.findByText('Can decide: carol, dave and others.')).toBeInTheDocument();
  });

  it('says that nobody can approve it any more, and that it can still be rejected', async () => {
    serve(detail({ approvers: { usernames: [], more: false } }));
    renderPage();
    expect(await screen.findByText('Nobody can approve it now. You can reject it.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Approve…' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Reject…' })).toBeEnabled();
  });

  it('shows a changed secret on the page and where the decision is confirmed', async () => {
    serve(
      detail({
        display: [
          { label: 'ssl.key.password', from: 'set, sensitive', to: 'a new value, not shown' },
          { label: 'Token', from: '••••', to: '••••' },
        ],
        clusterName: 'prod-eu',
        mfaVerified: true,
      }),
    );
    renderPage();
    const same = '••••, which reads the same before and after';
    const change = await screen.findByLabelText('The change');
    expect(change).toHaveTextContent('ssl.key.password');
    expect(change).toHaveTextContent('a new value, not shown');
    expect(change).toHaveTextContent(same);
    await userEvent.click(screen.getByRole('button', { name: 'Approve…' }));
    const recap = await screen.findByLabelText('The request');
    expect(recap).toHaveTextContent('set, sensitive → a new value, not shown');
    expect(recap).toHaveTextContent(same);
  });

  it('repeats the hint of a plugin that decides, whose approvers are not known', async () => {
    serve(detail());
    renderPage();
    expect(await screen.findByText('Anyone with the operator role on prod-eu can decide it.')).toBeInTheDocument();
  });

  it('says what a new policy would have held, with examples to open', async () => {
    const example = { id: 'e-1', summary: 'Purge queue ledger on prod-eu', at: '2026-10-06T10:00:00Z' };
    const since = new Date(Date.now() - 30 * 86_400_000).toISOString();
    const hindsight = { since, changes: 212, heldBefore: null, held: 14, untold: 3, examples: [example] };
    serve(detail({ hindsight }));
    const { unmount } = renderPage();
    const tried = await screen.findByRole('region', { name: 'Tried on earlier changes' });
    expect(tried).toHaveTextContent('Would have held 14 of 212 changes in the last 30 days.');
    expect(tried).toHaveTextContent('3 more cannot be judged: their kind, size or clusters were not recorded.');
    expect(within(tried).getByRole('link', { name: example.summary })).toHaveAttribute('href', '/operations/e-1');
    unmount();

    serve(detail({ hindsight: { ...hindsight, heldBefore: 9, held: 0, untold: 0, examples: [] } }));
    const update = renderPage();
    expect(
      await screen.findByText('Would have held none of 212 changes in the last 30 days, instead of 9.'),
    ).toBeInTheDocument();
    update.unmount();

    serve(detail({ hindsight: { ...hindsight, heldBefore: 14, held: null, untold: 0, examples: [] } }));
    renderPage();
    expect(await screen.findByText('It covers 14 of 212 changes in the last 30 days.')).toBeInTheDocument();
  });

  it('shows a value and what takes its place, one that goes, and a secret as hidden', async () => {
    serve(
      detail({
        display: [
          { label: 'Role', from: 'Operator', to: 'Operator' },
          { label: 'Max delivery attempts', from: '10', to: '3' },
          { label: 'Password', from: '[redacted]', to: '[redacted]' },
          { label: 'Permissions lost', from: 'message:send', to: null },
          { label: 'Expiry address', from: null, to: 'DLQ' },
        ],
      }),
    );
    renderPage();
    const value = async (term: string) => (await screen.findByText(term)).nextElementSibling;
    expect(await value('Max delivery attempts')).toHaveTextContent(/^10\s*becomes\s*3$/);
    expect(await value('Password')).toHaveTextContent('Hidden before and after');
    expect((await value('Permissions lost'))?.querySelector('del')).toHaveTextContent('message:send');
    expect(await value('Expiry address')).toHaveTextContent('DLQ');
    expect(await value('Role')).toHaveTextContent('Operator, which reads the same before and after');
  });

  it('states an effect it could not estimate as unavailable, never as zero', async () => {
    serve(detail({ effect: null as never }));
    renderPage();
    expect(await screen.findByText('How much it affects could not be estimated.')).toBeInTheDocument();
  });

  it('tells the requester someone else decides and offers Cancel, with no decision to make', async () => {
    serve(
      detail({
        mine: true,
        canDecide: false,
        canCancel: true,
        decideRefusal: 'You made this request, so someone else must decide it.',
        approvers: { usernames: ['carol'], more: false },
      }),
    );
    renderPage();
    const side = await screen.findByRole('complementary', { name: 'Request' });
    expect(side).toHaveTextContent('You asked');
    expect(side).toHaveTextContent('Only carol can decide it.');
    expect(side).toHaveTextContent('You are told in your inbox when it is decided.');
    expect(screen.queryByRole('button', { name: 'Approve…' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Cancel request' })).toBeInTheDocument();
  });

  it('says which policies hold it, what they ask, and where else it acts', async () => {
    serve(
      detail({
        policyRule: {
          ttlSeconds: 86_400,
          tolerancePct: 10,
          mfaRequired: true,
          policies: [
            { id: 'p-1', version: 3, name: 'Destructive changes' },
            { id: 'integrity', version: 1, name: 'Gate integrity' },
          ],
        },
        alsoActsOn: [
          { clusterId: 'c-2', name: 'orders-us' },
          { clusterId: null, name: null },
        ],
      }),
    );
    renderPage();
    const side = await screen.findByRole('complementary', { name: 'Decision' });
    await waitFor(() => expect(side).toHaveTextContent('Held by Destructive changes.'));
    // A link only once the reader's permissions are known.
    expect(await within(side).findByRole('link', { name: 'Destructive changes' })).toHaveAttribute(
      'href',
      '/admin/approvals/p-1',
    );
    expect(side).toHaveTextContent('A change to approvals always needs a second person.');
    expect(side).toHaveTextContent('May affect up to 10% more than approved.');
    expect(screen.getByRole('link', { name: 'orders-us' })).toBeInTheDocument();
    expect(screen.getByText('1 cluster you cannot see')).toBeInTheDocument();
    expect(screen.getByText('Approving needs a second factor')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Approve…' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Reject…' })).toBeEnabled();
    expect(screen.queryByText('Two people for destructive changes')).not.toBeInTheDocument();
  });

  it('tells the requester that nobody can approve it, and offers no change of access that would settle it', async () => {
    serve(detail({ mine: true, canDecide: false, canCancel: true, noApprover: 'Nobody else may approve this now.' }));
    renderPage();
    expect(await screen.findByText('No approver')).toBeInTheDocument();
    expect(screen.getByText('Nobody else may approve this now.')).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Open users' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Cancel request' })).toBeInTheDocument();
  });

  it('warns when the requester lost the permission', async () => {
    serve(detail({ requesterLacksPermission: true }));
    renderPage();
    expect(await screen.findByText('The requester lost the permission')).toBeInTheDocument();
  });

  it('shows an approved request as running, read-only', async () => {
    serve(detail({ canDecide: false }, { state: 'EXECUTING', approverUsername: 'bob' }));
    renderPage();
    expect((await screen.findByText('Approved')).closest('li')).toHaveTextContent('bob');
    expect(screen.queryByRole('complementary', { name: 'Decision' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Approve/ })).not.toBeInTheDocument();
  });

  it('shows a succeeded request with its outcome', async () => {
    serve(
      detail(
        { canDecide: false, outcomeDetail: 'Removed 1,204 messages.' },
        { state: 'SUCCEEDED', approverUsername: 'bob', finishedAt: '2026-10-07T10:05:00Z' },
      ),
    );
    renderPage();
    expect(await screen.findByText('Removed 1,204 messages.')).toBeInTheDocument();
    expect(screen.getAllByText('Succeeded').length).toBeGreaterThan(0);
  });

  it('shows a request refused at run time as an alert with its cause', async () => {
    serve(
      detail(
        { canDecide: false, outcomeDetail: 'The subscription changed since it was requested.' },
        { state: 'REFUSED', approverUsername: 'bob' },
      ),
    );
    renderPage();
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('The subscription changed since it was requested.');
    expect(alert).toHaveTextContent('Nothing was changed');
    expect(screen.getByRole('heading', { level: 2, name: 'As it was asked' })).toBeInTheDocument();
  });

  it('leaves out what was asked when the title says it all', async () => {
    serve(
      detail(
        { canDecide: false, effect: { count: 1, unit: 'teams', detail: null }, display: [] },
        { state: 'REJECTED', summary: 'Create team Payments', approverUsername: 'bob' },
      ),
    );
    renderPage();
    expect(await screen.findByRole('list', { name: 'Progress' })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'As it was asked' })).not.toBeInTheDocument();
  });

  it('shows a rejected request with the approver and their reason', async () => {
    serve(
      detail({ canDecide: false, decisionReason: 'Drain it instead' }, { state: 'REJECTED', approverUsername: 'bob' }),
    );
    renderPage();
    expect(await screen.findByText("The approver's reason")).toBeInTheDocument();
    expect(screen.getByText('“Drain it instead”')).toBeInTheDocument();
    expect(screen.getByText('Did not run')).toBeInTheDocument();
  });

  it('shows an expired request as closed, with no countdown and no decision', async () => {
    serve(detail({ canDecide: false }, { state: 'EXPIRED' }));
    renderPage();
    expect(await screen.findByText('Nobody decided in time')).toBeInTheDocument();
    expect(screen.queryByText(/left to decide$/)).not.toBeInTheDocument();
    expect(screen.queryByRole('complementary', { name: 'Decision' })).not.toBeInTheDocument();
  });

  it('says a request that does not exist, or is not the caller’s to see, cannot be shown', async () => {
    server.use(
      me(),
      http.get(PATH, () => problem('not-found', 404)),
    );
    renderPage();
    expect(await screen.findByRole('heading', { level: 1, name: 'Request not found' })).toBeInTheDocument();
    expect(screen.getByText('This request does not exist or you cannot see it')).toBeInTheDocument();
  });

  it('shows a failed read as an error with Retry', async () => {
    server.use(
      me(),
      http.get(PATH, () => problem('internal', 500)),
    );
    renderPage();
    expect(await screen.findByRole('alert')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /retry/i })).toBeInTheDocument();
  });

  it('counts down to expiry and asks again once the time is up', async () => {
    const soon = detail({}, { expiresAt: new Date(Date.now() + 1_500).toISOString() });
    const seen = serve(soon, detail({ canDecide: false }, { state: 'EXPIRED' }));
    renderPage();
    expect(await screen.findByText(/^\ds left to decide$/)).toBeInTheDocument();
    expect(await screen.findByText('Nobody decided in time')).toBeInTheDocument();
    expect(seen.gets).toBeGreaterThanOrEqual(2);
  });

  it('shows a long time left in hours and minutes', async () => {
    serve(detail({}, { expiresAt: new Date(Date.now() + 90 * 60_000 + 30_000).toISOString() }));
    renderPage();
    expect(await screen.findByText(/^1h 30m left to decide$/)).toBeInTheDocument();
  });

  it('approves after a confirmation that repeats what is approved, bound to what was shown', async () => {
    const sent: HeldDecision[] = [];
    serve(detail(), detail({ canDecide: false }, { state: 'EXECUTING', approverUsername: 'bob' }));
    server.use(
      http.post(`${PATH}/decision`, async ({ request }) => {
        sent.push((await request.json()) as HeldDecision);
        return HttpResponse.json(detail({ canDecide: false }, { state: 'EXECUTING', approverUsername: 'bob' }));
      }),
    );
    renderPage();
    const user = userEvent.setup();
    const trigger = await screen.findByRole('button', { name: 'Approve…' });
    await user.click(trigger);
    const dialog = await screen.findByRole('dialog', { name: 'Approve this request?' });
    expect(dialog).toHaveTextContent('Purge subscription orders.dlq on prod-eu');
    expect(dialog).toHaveTextContent('1,204 messages');
    // Keyboard: focus starts inside the dialog, Escape dismisses it, and focus returns to the trigger.
    expect(dialog).toContainElement(document.activeElement as HTMLElement);
    await user.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    await waitFor(() => expect(trigger).toHaveFocus());

    await user.click(trigger);
    await holdButton(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Approve' }));
    await waitFor(() => expect(sent).toHaveLength(1));
    expect(sent[0]).toEqual({ vote: 'APPROVE', reason: null, paramsHash: 'hash-1', version: 3 });
    expect((await screen.findByText('Approved')).closest('li')).toHaveTextContent('bob');
  });

  it('requires a reason to reject, beside the field', async () => {
    const sent: HeldDecision[] = [];
    serve(detail());
    server.use(
      http.post(`${PATH}/decision`, async ({ request }) => {
        sent.push((await request.json()) as HeldDecision);
        return HttpResponse.json(
          detail({ canDecide: false, decisionReason: 'Drain it instead' }, { state: 'REJECTED' }),
        );
      }),
    );
    renderPage();
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Reject…' }));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    const reason = screen.getByRole('textbox', { name: 'Reason' });
    expect(reason).toHaveFocus();
    expect(screen.getByText('Give a reason to reject: the requester reads it.')).toBeInTheDocument();

    await user.type(reason, 'Drain it instead');
    await user.click(screen.getByRole('button', { name: 'Reject…' }));
    const dialog = await screen.findByRole('dialog', { name: 'Reject this request?' });
    expect(dialog).toHaveTextContent('Drain it instead');
    await user.click(within(dialog).getByRole('button', { name: 'Reject' }));
    await waitFor(() => expect(sent).toHaveLength(1));
    expect(sent[0]).toMatchObject({ vote: 'REJECT', reason: 'Drain it instead' });
  });

  it('refetches and says so when the request changed while it was being reviewed', async () => {
    const seen = serve(detail(), detail({ version: 4, paramsHash: 'hash-2' }));
    server.use(
      http.post(`${PATH}/decision`, () =>
        problem('held-operation-changed', 409, 'The request changed after you opened it.'),
      ),
    );
    renderPage();
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Approve…' }));
    await holdButton(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Approve' }));
    expect(await screen.findByText('The request changed')).toBeInTheDocument();
    expect(screen.getByText(/nothing was decided/)).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    await waitFor(() => expect(seen.gets).toBeGreaterThanOrEqual(2));
  });

  it('asks a stale session to confirm it is you, then sends the same vote again', async () => {
    let signedIn = new Date(Date.now() - 3_600_000).toISOString();
    const sent: HeldDecision[] = [];
    serve(detail());
    server.use(
      http.get('*/api/v1/auth/me', () =>
        HttpResponse.json({
          id: 'u-bob',
          username: 'bob',
          mustChangePassword: false,
          grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['*'] }],
          reauthentication: { method: 'PASSWORD', startPath: null, authenticatedAt: signedIn, windowSeconds: 300 },
        }),
      ),
      http.post(`${PATH}/decision`, async ({ request }) => {
        sent.push((await request.json()) as HeldDecision);
        if (new Date(signedIn).getTime() < Date.now() - 300_000) return problem('reauthentication-required', 403);
        return HttpResponse.json(detail({ canDecide: false }, { state: 'EXECUTING', approverUsername: 'bob' }));
      }),
      http.post('*/api/v1/auth/reauthenticate', () => {
        signedIn = new Date().toISOString();
        return HttpResponse.json({ status: 'AUTHENTICATED', methods: [] });
      }),
    );
    renderPage();
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Approve…' }));
    await holdButton(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Approve' }));
    await user.type(await screen.findByLabelText('Your password'), 'secret');
    await user.click(screen.getByRole('button', { name: 'Confirm' }));
    await waitFor(() => expect(sent).toHaveLength(2));
    expect(sent[1]).toEqual(sent[0]);
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  });

  it('shows a refused vote in the dialog with its reason', async () => {
    serve(detail());
    server.use(
      http.post(`${PATH}/decision`, () =>
        problem('vote-refused', 403, 'You approved a change to this subscription today.'),
      ),
    );
    renderPage();
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Approve…' }));
    const dialog = await screen.findByRole('dialog');
    await holdButton(within(dialog).getByRole('button', { name: 'Approve' }));
    expect(
      await within(dialog).findByText('You approved a change to this subscription today.', { exact: false }),
    ).toBeVisible();
  });

  it('lets the requester cancel after a confirmation saying what cancelling does', async () => {
    let cancelled = 0;
    const closed = detail({ mine: true, canDecide: false, canCancel: false }, { state: 'CANCELLED' });
    serve(detail({ mine: true, canDecide: false, canCancel: true }), closed);
    server.use(
      http.post(`${PATH}/cancel`, () => {
        cancelled += 1;
        return HttpResponse.json(closed);
      }),
    );
    renderPage();
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Cancel request' }));
    const dialog = await screen.findByRole('dialog', { name: 'Cancel this request?' });
    expect(dialog).toHaveTextContent('It will not run, and its approvers are told it was cancelled.');
    expect(dialog).toHaveTextContent('Purge subscription orders.dlq on prod-eu');
    await user.click(within(dialog).getByRole('button', { name: 'Cancel request' }));
    await waitFor(() => expect(cancelled).toBe(1));
    expect(await screen.findByText('Did not run')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Cancel request' })).not.toBeInTheDocument();
  });

  it('shows a provider’s decision controls above Rahdar’s own', async () => {
    serve(detail());
    const provider = defineFeature({
      contract: CONTRACT,
      id: 'rr',
      slots: {
        'approval.decision': [
          {
            id: 'policy-check',
            order: 0,
            Component: ({ heldOperation }) => <p>Policy check for {heldOperation.operation.summary}</p>,
          },
        ],
      },
    });
    renderPage([provider]);
    expect(await screen.findByText('Policy check for Purge subscription orders.dlq on prod-eu')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Approve…' })).toBeInTheDocument();
  });
});
