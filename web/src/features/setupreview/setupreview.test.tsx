import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { ledger } from '../../test/features.ts';
import { ARTEMIS_KINDS, ARTEMIS_SYSTEM } from '../../test/wire.ts';
import { http, HttpResponse } from 'msw';
import { Notifications, notifications } from '@mantine/notifications';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderAppAt, renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { paged } from '../../kernel/api/paging.ts';

const CLUSTER = 'c1';

function finding(over: Record<string, unknown> = {}) {
  return {
    code: 'HA_SINGLE_PAIR_QUORUM',
    category: 'HIGH_AVAILABILITY',
    severity: 'CRITICAL',
    subject: 'cluster',
    subjectLabel: 'cluster',
    title: 'A single replication pair cannot win a quorum vote, so a network partition splits the brain',
    impact: 'With one primary there is nobody to vote.',
    evidence: [{ node: 'primary', key: 'HAPolicy', value: 'Replication Primary w/quorum voting' }],
    recommendation: 'Coordinate the pair through a distributed lock manager.',
    snippet: '<ha-policy/>',
    caveats: ['network-check-list is not visible.'],
    appliable: false,
    firstSeenAt: '2026-09-24T10:00:00Z',
    lastSeenAt: '2026-09-24T10:00:00Z',
    stale: false,
    acceptance: null,
    ...over,
  };
}

function review(over: Record<string, unknown> = {}) {
  return {
    clusterId: CLUSTER,
    reviewedAt: new Date().toISOString(),
    durationMs: 120,
    nodesTotal: 2,
    nodesReviewed: 2,
    clusterEvaluated: true,
    nodes: [
      { nodeId: 'n1', nodeName: 'primary', live: true, reviewed: true, reason: null },
      { nodeId: 'n2', nodeName: 'backup', live: false, reviewed: true, reason: null },
    ],
    findings: [
      finding(),
      finding({
        code: 'MESSAGES_NO_EXPIRY_ADDRESS',
        category: 'MESSAGE_SAFETY',
        severity: 'INFO',
        subject: 'node:n1',
        subjectLabel: 'primary',
        title: 'No expiry address on primary: expired messages are discarded',
        appliable: true,
      }),
    ],
    notAssessed: [],
    open: { critical: 1, warning: 0, info: 1 },
    accepted: 0,
    rulesInCatalogue: 22,
    notice: null,
    ...over,
  };
}

/** What the shell itself reads on any cluster screen, plus this view's review. */
function shell(reviewBody: () => Record<string, unknown>) {
  server.use(
    http.get('*/api/v1/clusters', () =>
      HttpResponse.json(
        paged([
          {
            id: CLUSTER,
            name: 'prod',
            system: { id: 'artemis', name: 'Apache ActiveMQ Artemis' },
            health: 'OK',
            nodeCount: 2,
          },
        ]),
      ),
    ),
    http.get('*/api/v1/environments', () => HttpResponse.json(paged([]))),
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'ops',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['*'] }],
      }),
    ),
    http.get('*/api/v1/alerts/firing/counts', () => HttpResponse.json(paged([]))),
    http.get(`*/api/v1/clusters/${CLUSTER}/subscriptions`, () =>
      HttpResponse.json({ data: [], count: 0, page: 1, pageSize: 50 }),
    ),
    http.get(`*/api/v1/clusters/${CLUSTER}/setup-review`, () => HttpResponse.json(reviewBody())),
    http.get(`*/api/v1/clusters/${CLUSTER}`, () =>
      HttpResponse.json({
        system: ARTEMIS_SYSTEM,
        kinds: ARTEMIS_KINDS,
        id: CLUSTER,
        name: 'prod',
        description: null,
        topology: { clusterId: CLUSTER, nodes: [], unmanaged: [] },
        health: { clusterId: CLUSTER, level: 'OK', splitBrain: 'NONE', replicationBehind: false, notes: [] },
        features: ledger(),
      }),
    ),
  );
}

/** The application at the view, with the toast host the real application mounts above the router. */
function renderView(search = '') {
  renderWithProviders(<Notifications />);
  return renderAppAt(`/clusters/${CLUSTER}/setup-review${search}`);
}

/** A finding's row, opened: its evidence, fix and actions show only once the row is expanded. */
async function opened(name: RegExp) {
  const card = await screen.findByRole('article', { name });
  const toggle = within(card).queryByRole('button', { expanded: false });
  if (toggle) await userEvent.click(toggle);
  return card;
}

describe('Setup review', () => {
  beforeEach(() => shell(() => review()));
  afterEach(() => act(() => notifications.clean()));

  it('explains what it checks before the first review', async () => {
    shell(() => review({ reviewedAt: null, findings: [], nodes: [], nodesTotal: 0, nodesReviewed: 0 }));
    renderView();

    expect(await screen.findByText('Not reviewed yet')).toBeInTheDocument();
    expect(screen.getByText(/The first review runs shortly/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Review now' })).toBeEnabled();
  });

  it('shows findings worst first, with severity in words, evidence and the fix', async () => {
    renderView();

    const card = await opened(/single replication pair/);
    expect(within(card).getByText('Critical')).toBeInTheDocument();
    expect(within(card).getByRole('table', { name: 'Evidence for HA_SINGLE_PAIR_QUORUM' })).toHaveTextContent(
      'Replication Primary w/quorum voting',
    );
    expect(
      within(card).getByRole('button', { name: 'Copy the configuration for HA_SINGLE_PAIR_QUORUM' }),
    ).toBeInTheDocument();
    expect(within(card).getByText(/Note: network-check-list/)).toBeInTheDocument();
    const summary = screen.getByRole('region', { name: 'Review' });
    expect(within(summary).getByText('1 critical, 1 info open')).toBeInTheDocument();
    expect(within(summary).getByText(/reviewed .* · 2 of 2 nodes read · 22 rules checked/)).toBeInTheDocument();
    const info = await opened(/No expiry address/);
    expect(within(info).getByRole('link', { name: 'Apply it in Broker configuration' })).toHaveAttribute(
      'href',
      `/clusters/${CLUSTER}/artemis/configuration`,
    );
  });

  it('names a node it could not read rather than presenting it as healthy', async () => {
    shell(() =>
      review({
        nodesReviewed: 1,
        clusterEvaluated: false,
        nodes: [
          { nodeId: 'n1', nodeName: 'primary', live: true, reviewed: true, reason: null },
          { nodeId: 'n3', nodeName: 'other', live: true, reviewed: false, reason: 'Nothing answered at this address.' },
        ],
        findings: [],
        open: { critical: 0, warning: 0, info: 0 },
      }),
    );
    renderView();

    expect(await screen.findByText('1 node not reviewed')).toBeInTheDocument();
    expect(screen.getByText(/Nothing answered at this address/)).toBeInTheDocument();
    expect(screen.getByText(/Some rules did not run/)).toBeInTheDocument();
    expect(screen.getByText(/Settings the brokers do not report were not checked/)).toBeInTheDocument();
  });

  it('blames no node for a rule that could not run when every node was read', async () => {
    shell(() =>
      review({
        clusterEvaluated: false,
        notAssessed: [
          {
            code: 'RABBITMQ_GUEST_USER',
            subject: 'cluster',
            subjectLabel: 'cluster',
            reason: 'Not administrator user.',
          },
        ],
      }),
    );
    renderView();

    expect(
      await screen.findByText('Some rules could not run. The reasons are at the end of the page.'),
    ).toBeInTheDocument();
    expect(screen.queryByText(/did not answer/)).not.toBeInTheDocument();
  });

  it('says a filter emptied the view and offers to clear it', async () => {
    const user = userEvent.setup();
    renderView('?severity=WARNING');

    expect(await screen.findByText(/No findings match this filter/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Clear filters' }));
    expect(await screen.findByRole('article', { name: /single replication pair/ })).toBeInTheDocument();
  });

  it('accepts a risk with a required reason, by keyboard, and returns focus', async () => {
    let body: Record<string, unknown> | null = null;
    server.use(
      http.post(`*/api/v1/clusters/${CLUSTER}/setup-review/acceptances`, async ({ request }) => {
        body = (await request.json()) as Record<string, unknown>;
        return HttpResponse.json(
          review({
            findings: [
              finding({
                acceptance: {
                  reason: 'dev only',
                  acceptedBy: 'ops',
                  createdAt: new Date().toISOString(),
                  expiresAt: null,
                  active: true,
                },
              }),
            ],
            open: { critical: 0, warning: 0, info: 0 },
            accepted: 1,
          }),
        );
      }),
    );
    const user = userEvent.setup();
    renderView();

    const card = await opened(/single replication pair/);
    const trigger = within(card).getByRole('button', { name: 'Accept as a known risk…' });
    await user.click(trigger);
    const dialog = await screen.findByRole('dialog', { name: 'Accept as a known risk' });

    await user.click(within(dialog).getByRole('button', { name: 'Accept the risk' }));
    expect(await within(dialog).findByText('A reason is required.')).toBeInTheDocument();
    expect(body).toBeNull();

    await user.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    await waitFor(() => expect(trigger).toHaveFocus());

    await user.click(trigger);
    const again = await screen.findByRole('dialog', { name: 'Accept as a known risk' });
    await user.type(within(again).getByLabelText(/^Reason/), 'dev only');
    await user.click(within(again).getByRole('button', { name: 'Accept the risk' }));

    const accepted = await screen.findByRole('article', { name: /single replication pair/ });
    await waitFor(() => expect(accepted).toHaveTextContent('Accepted as a known risk by ops'));
    expect(within(accepted).getByRole('button', { name: 'Revoke acceptance' })).toBeInTheDocument();
    expect(body).toMatchObject({ code: 'HA_SINGLE_PAIR_QUORUM', subject: 'cluster', reason: 'dev only' });
    expect((body as unknown as { expiresAt: string }).expiresAt).toBeTruthy();
    expect(await screen.findByText('Accepted HA_SINGLE_PAIR_QUORUM as a known risk')).toBeInTheDocument();

    let revoked = '';
    server.use(
      http.delete(`*/api/v1/clusters/${CLUSTER}/setup-review/acceptances`, ({ request }) => {
        revoked = new URL(request.url).search;
        return HttpResponse.json(review());
      }),
    );
    await user.click(screen.getByRole('button', { name: 'Undo' }));
    expect(await screen.findByText('Put back the finding HA_SINGLE_PAIR_QUORUM')).toBeInTheDocument();
    expect(revoked).toBe('?code=HA_SINGLE_PAIR_QUORUM&subject=cluster');
  });

  it('reports a review that was too soon as one that did not run, in words', async () => {
    server.use(
      http.post(`*/api/v1/clusters/${CLUSTER}/setup-review/run`, () =>
        HttpResponse.json(
          review({ notice: 'Reviewed 3s ago; the next review can run in 27s. Showing the last review.' }),
        ),
      ),
    );
    const user = userEvent.setup();
    renderView();

    await user.click(await screen.findByRole('button', { name: 'Review now' }));
    // Nothing ran, so it is said as such, with the cause and what is shown instead.
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Could not run the setup review');
    expect(alert).toHaveTextContent('the next review can run in 27s');
    expect(alert).toHaveTextContent('The last review is shown.');
  });

  it('says the review could not be loaded, with a retry, instead of showing nothing', async () => {
    server.use(
      http.get(`*/api/v1/clusters/${CLUSTER}/setup-review`, () =>
        HttpResponse.json({ title: 'Unavailable', detail: 'The database is down' }, { status: 503 }),
      ),
    );
    renderView();

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('The database is down');
    expect(within(alert).getByRole('button', { name: 'Retry' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 1, name: 'Setup review' })).toBeInTheDocument();
  });

  it('says a review that failed to run did not run, and what next', async () => {
    server.use(
      http.post(`*/api/v1/clusters/${CLUSTER}/setup-review/run`, () =>
        HttpResponse.json({ title: 'Unavailable', detail: 'No node answered.' }, { status: 503 }),
      ),
    );
    const user = userEvent.setup();
    renderView();

    await user.click(await screen.findByRole('button', { name: 'Review now' }));
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Could not run the setup review');
    expect(alert).toHaveTextContent('No node answered. Nothing was changed on a broker. Try again.');
  });

  it('announces a finished review', async () => {
    server.use(http.post(`*/api/v1/clusters/${CLUSTER}/setup-review/run`, () => HttpResponse.json(review())));
    const user = userEvent.setup();
    renderView();

    await user.click(await screen.findByRole('button', { name: 'Review now' }));
    expect(await screen.findByText('Ran the setup review')).toBeInTheDocument();
  });

  it('keeps the accept control visible but disabled, with the reason, without alert:write', async () => {
    server.use(
      http.get('*/api/v1/auth/me', () =>
        HttpResponse.json({
          id: 'u1',
          username: 'ops',
          mustChangePassword: false,
          grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['cluster:read'] }],
        }),
      ),
    );
    renderView();

    const card = await opened(/single replication pair/);
    await waitFor(() => expect(within(card).getByRole('button', { name: 'Accept as a known risk…' })).toBeDisabled());
    expect(screen.getByText(/needs the alert:write permission on this cluster/)).toBeInTheDocument();
  });

  it('keeps the dialog open and says why a risk was not accepted', async () => {
    server.use(
      http.post(`*/api/v1/clusters/${CLUSTER}/setup-review/acceptances`, () =>
        HttpResponse.json({ title: 'Conflict', detail: 'This finding no longer exists.' }, { status: 409 }),
      ),
    );
    const user = userEvent.setup();
    renderView();

    const card = await opened(/single replication pair/);
    await user.click(within(card).getByRole('button', { name: 'Accept as a known risk…' }));
    const dialog = await screen.findByRole('dialog', { name: 'Accept as a known risk' });
    await user.type(within(dialog).getByLabelText(/^Reason/), 'dev only');
    await user.click(within(dialog).getByRole('button', { name: 'Accept the risk' }));

    expect(await within(dialog).findByRole('alert')).toHaveTextContent('This finding no longer exists.');
    expect(screen.getByRole('dialog', { name: 'Accept as a known risk' })).toBeInTheDocument();
  });

  it('revokes an acceptance and says so, and says why and what next when it fails', async () => {
    const accepted = finding({
      acceptance: {
        reason: 'dev only',
        acceptedBy: 'ops',
        createdAt: new Date().toISOString(),
        expiresAt: null,
        active: true,
      },
    });
    shell(() => review({ findings: [accepted], open: { critical: 0, warning: 0, info: 0 }, accepted: 1 }));
    let reply: Response = HttpResponse.json({ title: 'Conflict', detail: 'It was revoked already.' }, { status: 409 });
    server.use(http.delete(`*/api/v1/clusters/${CLUSTER}/setup-review/acceptances`, () => reply));
    const user = userEvent.setup();
    renderView();

    await opened(/single replication pair/);
    await user.click(await screen.findByRole('button', { name: 'Revoke acceptance' }));
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Could not revoke the acceptance of HA_SINGLE_PAIR_QUORUM');
    expect(alert).toHaveTextContent('It was revoked already. The finding is still accepted. Try again.');

    reply = HttpResponse.json(review());
    await user.click(screen.getByRole('button', { name: 'Revoke acceptance' }));
    expect(await screen.findByText('Revoked the acceptance of HA_SINGLE_PAIR_QUORUM')).toBeInTheDocument();
  });

  it('is one page with one h1, its categories as h2 and the evidence of each finding in a table', async () => {
    renderView();

    await opened(/single replication pair/);
    await opened(/No expiry address/);
    expect(screen.getAllByRole('heading', { level: 1 })).toHaveLength(1);
    expect(screen.getByRole('heading', { level: 2, name: '2 open findings' })).toBeInTheDocument();
    expect(screen.getAllByRole('table')).toHaveLength(2);
  });

  it('shows each finding as one row, closed, and opens it by keyboard to its evidence and actions', async () => {
    const user = userEvent.setup();
    renderView();
    const card = await screen.findByRole('article', { name: /single replication pair/ });
    const toggle = within(card).getByRole('button', { expanded: false });
    expect(toggle).toHaveTextContent(/Critical.*single replication pair.*High availability.*first seen/);
    expect(within(card).queryByRole('table')).toBeNull();
    toggle.focus();
    await user.keyboard('{Enter}');
    expect(toggle).toHaveAttribute('aria-expanded', 'true');
    expect(within(card).getByRole('table', { name: 'Evidence for HA_SINGLE_PAIR_QUORUM' })).toBeInTheDocument();
    expect(within(card).getByRole('button', { name: 'Accept as a known risk…' })).toBeInTheDocument();
    // A small evidence table offers no Columns menu.
    expect(within(card).queryByRole('button', { name: /Columns/ })).toBeNull();
  });

  it('says an acceptance waits for approval, and closes the dialog', async () => {
    server.use(
      http.post(`*/api/v1/clusters/${CLUSTER}/setup-review/acceptances`, () =>
        HttpResponse.json(
          { heldOperation: { id: 'h-1', summary: 'Accept the risk' } },
          { status: 202, headers: { 'X-Rahdar-Held-Operation': 'h-1' } },
        ),
      ),
    );
    const user = userEvent.setup();
    renderView();

    const card = await opened(/single replication pair/);
    await user.click(within(card).getByRole('button', { name: 'Accept as a known risk…' }));
    const dialog = await screen.findByRole('dialog', { name: 'Accept as a known risk' });
    await user.type(within(dialog).getByLabelText(/^Reason/), 'dev only');
    await user.click(within(dialog).getByRole('button', { name: 'Accept the risk' }));

    expect(await screen.findByText(/Accept the risk waits for a second person/)).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  });
});
