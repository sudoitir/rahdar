import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { notifications } from '@mantine/notifications';

import { paged } from '../../kernel/api/paging.ts';
import { setDisplayZone } from '../../kernel/time/timezone.ts';
import { holding } from '../../test/access.ts';
import { plan } from '../../test/fixtures.ts';
import { holdButton, holdByKeyboard } from '../../test/hold.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import type { Hold, HoldPage, PendingRelease, ReleasePreview } from './api.ts';
import { frees, hold, HOLD_ID, holdPage, pendingRelease, released, RELEASE_REQUEST, retention } from './fixtures.ts';

const LIST = '/admin?tab=legal-holds';
const ONE = `/admin/legal-holds/${HOLD_ID}`;

const problem = (slug: string, status: number, detail: string) =>
  HttpResponse.json(
    { type: `https://rahdar.dev/problems/${slug}`, title: slug, status, detail },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  );

interface World {
  holds?: Hold[];
  over?: Partial<HoldPage>;
  pending?: PendingRelease[];
  preview?: ReleasePreview;
  outcome?: 'RUN' | 'HOLD' | 'DENY';
  permissions?: string[];
  kept?: ReturnType<typeof retention>;
}

function serve({
  holds = [hold()],
  over,
  pending = [],
  preview = frees(),
  outcome = 'RUN',
  permissions = ['audit:hold', 'user:admin', 'cluster:read', 'environment:read'],
  kept = retention(),
}: World = {}) {
  server.use(
    holding(...permissions),
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u-nadia',
        username: 'nadia',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions }],
      }),
    ),
    http.get('*/api/v1/clusters', () => HttpResponse.json(paged([]))),
    http.get('*/api/v1/environments', () => HttpResponse.json(paged([]))),
    http.get('*/api/v1/users', () => HttpResponse.json(paged([]))),
    http.get('*/api/v1/alerts/firing/counts', () => HttpResponse.json(paged([]))),
    http.get('*/api/v1/legal-holds', ({ request }) => {
      const active = new URL(request.url).searchParams.get('active') === 'true';
      return HttpResponse.json(
        holdPage(
          holds.filter((one) => one.active === active),
          over,
        ),
      );
    }),
    http.get('*/api/v1/legal-holds/retention', () => HttpResponse.json(kept)),
    http.get('*/api/v1/legal-holds/pending', () => HttpResponse.json(paged(pending))),
    http.get('*/api/v1/legal-holds/:id', ({ params }) => {
      const found = holds.find(({ id }) => id === params.id);
      return found ? HttpResponse.json(found) : problem('not-found', 404, 'Gone.');
    }),
    http.get('*/api/v1/legal-holds/:id/release-preview', () => HttpResponse.json(preview)),
    http.post('*/api/v1/operations/types/legal-hold.release/preview', () =>
      HttpResponse.json(plan({ type: 'legal-hold.release', outcome })),
    ),
    http.post('*/api/v1/legal-holds/preview', () =>
      HttpResponse.json({ rows: 1204, atLeast: false, months: [{ month: '2026-06', rows: 1204 }] }),
    ),
  );
}

beforeEach(() => {
  setDisplayZone('UTC');
  serve();
});
afterEach(() => {
  setDisplayZone('auto');
  act(() => notifications.clean());
});

describe('the list of legal holds', () => {
  it('says what is held, why, by whom, and what the retention is', async () => {
    renderAppAt(LIST);
    const list = await screen.findByRole('list', { name: 'Active legal holds' });
    const row = within(list).getByRole('listitem');
    expect(within(row).getByRole('link', { name: /Payment dispute/ })).toHaveAttribute('href', ONE);
    expect(row).toHaveTextContent('Everything by jonas.weber, 2026-06-01 to 2026-08-31');
    expect(row).toHaveTextContent('nadia.rahimi');
    expect(await screen.findByText(/1 legal hold keeps audit records past their 90 days/)).toHaveTextContent(
      'Next deletion 2026-12-19 03:30:00Z',
    );
    expect(screen.getByRole('link', { name: 'Place a hold' })).toHaveAttribute('href', '/admin/legal-holds/new');
  });

  it('says what an empty list means for the trail', async () => {
    serve({ holds: [] });
    renderAppAt(LIST);
    expect(await screen.findByRole('region', { name: 'Nothing is held' })).toBeInTheDocument();
    expect(await screen.findByText(/Audit records are deleted after 90 days/)).toBeInTheDocument();
  });

  it('shows a failed read as one, never as an empty list', async () => {
    server.use(http.get('*/api/v1/legal-holds', () => problem('internal', 500, 'The database did not answer.')));
    renderAppAt(LIST);
    expect(await screen.findByText(/The database did not answer/, undefined, { timeout: 8000 })).toBeInTheDocument();
    expect(screen.queryByText('Nothing is held')).not.toBeInTheDocument();
  }, 10_000);

  it('keeps the button visible and explains it without the permission', async () => {
    serve({ permissions: ['user:admin'] });
    renderAppAt(LIST);
    expect(await screen.findByText('You cannot see legal holds')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Place a hold' })).toBeDisabled();
    await userEvent.click(screen.getByRole('button', { name: 'Why placing a hold is unavailable' }));
    expect(await screen.findByText(/audit:hold" permission on this installation/)).toBeInTheDocument();
  });

  it('says that no more can be placed, and that an upgrade is under way', async () => {
    serve({ over: { active: 200, instancesWithoutHolds: 2 } });
    renderAppAt(LIST);
    expect(await screen.findByText(/2 instances run an older release/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Place a hold' })).toBeDisabled();
  });

  it('marks a hold whose release waits for a second person', async () => {
    serve({ pending: [pendingRelease()] });
    renderAppAt(LIST);
    expect(await screen.findByRole('link', { name: 'Release waits for a second person' })).toHaveAttribute(
      'href',
      `/operations/${RELEASE_REQUEST}`,
    );
  });

  it('keeps the released ones, with who ended them and why', async () => {
    serve({ holds: [hold(), released({ id: 'r1', reason: 'Old case' })] });
    renderAppAt(LIST);
    await userEvent.click(await screen.findByRole('radio', { name: 'Released' }));
    const list = await screen.findByRole('list', { name: 'Released legal holds' });
    expect(list).toHaveTextContent('Old case');
    expect(list).toHaveTextContent('The case is closed.');
    expect(list).toHaveTextContent('Released by nadia.rahimi');
  });
});

describe('releasing', () => {
  const open = async () => {
    renderAppAt(ONE);
    await userEvent.click(await screen.findByRole('button', { name: 'Release…' }));
    return screen.findByRole('dialog', { name: 'Release this legal hold?' });
  };

  it('says first what is deleted, when, and what stays, and needs a reason and a hold', async () => {
    let sent: unknown;
    server.use(
      http.post('*/api/v1/legal-holds/:id/release', async ({ request }) => {
        sent = await request.json();
        return HttpResponse.json(released());
      }),
    );
    const dialog = await open();
    expect(await within(dialog).findByText('12,480 records are deleted by 2026-12-19 03:30:00Z.')).toBeInTheDocument();
    expect(dialog).toHaveTextContent('312 records stay: another hold covers them.');
    const button = await within(dialog).findByRole('button', { name: /^Release and delete 12,480 records/ });
    expect(button).toBeDisabled();

    await userEvent.type(within(dialog).getByRole('textbox', { name: 'Why it is released' }), 'Case closed');
    await userEvent.click(button);
    expect(sent).toBeUndefined();
    await holdButton(button);
    await waitFor(() => expect(sent).toEqual({ reason: 'Case closed' }));
  });

  it('works from the keyboard alone', async () => {
    let calls = 0;
    server.use(
      http.post('*/api/v1/legal-holds/:id/release', () => {
        calls += 1;
        return HttpResponse.json(released());
      }),
    );
    renderAppAt(ONE);
    const release = await screen.findByRole('button', { name: 'Release…' });
    release.focus();
    await userEvent.keyboard('{Enter}');
    const dialog = await screen.findByRole('dialog', { name: 'Release this legal hold?' });
    await within(dialog).findByText(/12,480 records are deleted/);
    const cancel = within(dialog).getByRole('button', { name: 'Cancel' });
    await waitFor(() => expect(cancel).toHaveFocus());
    const reason = within(dialog).getByRole('textbox', { name: 'Why it is released' });
    for (let i = 0; i < 6 && document.activeElement !== reason; i += 1) await userEvent.tab({ shift: true });
    expect(reason).toHaveFocus();
    await userEvent.keyboard('Case closed');
    await userEvent.tab();
    const confirm = within(dialog).getByRole('button', { name: /^Release and delete/ });
    expect(confirm).toHaveFocus();
    await holdByKeyboard(confirm);
    await waitFor(() => expect(calls).toBe(1));
  });

  it('says that a second person decides, and shows the request once asked', async () => {
    serve({ outcome: 'HOLD' });
    server.use(
      http.post('*/api/v1/legal-holds/:id/release', () =>
        HttpResponse.json(
          { heldOperation: { id: RELEASE_REQUEST, summary: 'Release', expiresAt: '2099-01-01T00:00:00Z', link: '' } },
          { status: 202, headers: { 'X-Rahdar-Held-Operation': RELEASE_REQUEST } },
        ),
      ),
    );
    const dialog = await open();
    expect(await within(dialog).findByText(/A second person must approve it first/)).toBeInTheDocument();
    expect(dialog).toHaveTextContent('At least 12,480 records are deleted at the first clean-up after approval.');
    await userEvent.type(within(dialog).getByRole('textbox', { name: 'Why it is released' }), 'Case closed');
    serve({ outcome: 'HOLD', pending: [pendingRelease()] });
    server.use(
      http.post('*/api/v1/legal-holds/:id/release', () =>
        HttpResponse.json(
          { heldOperation: { id: RELEASE_REQUEST, summary: 'Release', expiresAt: '2099-01-01T00:00:00Z', link: '' } },
          { status: 202, headers: { 'X-Rahdar-Held-Operation': RELEASE_REQUEST } },
        ),
      ),
    );
    await holdButton(
      within(dialog).getByRole('button', { name: /^Ask to release and delete at least 12,480 records/ }),
    );
    expect(await screen.findByText('Its release waits for a second person')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Release…' })).not.toBeInTheDocument();
  });

  it('says that nothing is deleted while the trail is kept for ever', async () => {
    serve({
      preview: frees({
        retention: retention({ retention: 'forever', cutoff: null }),
        months: [{ month: '2026-06', due: 0, undelivered: 0, later: 40, kept: 0 }],
        atLeast: true,
      }),
    });
    const dialog = await open();
    expect(await within(dialog).findByText('No record is deleted now.')).toBeInTheDocument();
    expect(dialog).toHaveTextContent('At least 40 records stay: audit records are kept for ever.');
    expect(within(dialog).getByRole('button', { name: /^Release the hold/ })).toBeInTheDocument();
  });

  it('says that the reach is unknown, never that it is nothing', async () => {
    serve({ preview: frees({ months: [], purgeRefused: 'The plugin acme-archive does not answer.' }) });
    const dialog = await open();
    expect(await within(dialog).findByText(/How many records would be deleted is not known/)).toHaveTextContent(
      'The plugin acme-archive does not answer.',
    );
    expect(within(dialog).queryByText('No record is deleted now.')).not.toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: /^Release an unknown number of records/ })).toBeInTheDocument();
  });
});

describe('what a count cannot say', () => {
  const open = async () => {
    await userEvent.click(await screen.findByRole('button', { name: 'Release…' }));
    return screen.findByRole('dialog', { name: 'Release this legal hold?' });
  };

  it('never reads a count that ran out of time as none', async () => {
    serve({ preview: frees({ months: [], atLeast: true }) });
    renderAppAt(ONE);
    expect(await screen.findByText('How many records it keeps is not known.')).toBeInTheDocument();
    expect(screen.queryByText(/No record matches/)).not.toBeInTheDocument();
    const dialog = await open();
    expect(
      await within(dialog).findByText('How many records are deleted by 2026-12-19 03:30:00Z is not known.'),
    ).toBeInTheDocument();
    expect(within(dialog).queryByText('No record is deleted now.')).not.toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: /^Release an unknown number of records/ })).toBeInTheDocument();
  });

  it('says so too beside a hold that is being written', async () => {
    server.use(
      http.post('*/api/v1/legal-holds/preview', () => HttpResponse.json({ rows: 0, atLeast: true, months: [] })),
    );
    renderAppAt('/admin/legal-holds/new?user=alice');
    expect(await screen.findByText('Number not known', undefined, { timeout: 4000 })).toBeInTheDocument();
    expect(screen.queryByText('No record yet')).not.toBeInTheDocument();
  });

  it('counts again each time it opens, and cannot be confirmed on the count before', async () => {
    renderAppAt(ONE);
    expect(await screen.findByText(/12,792 records/)).toBeInTheDocument();
    let answer: (() => void) | undefined;
    server.use(
      http.get('*/api/v1/legal-holds/:id/release-preview', async () => {
        await new Promise<void>((resolve) => {
          answer = resolve;
        });
        return HttpResponse.json(frees({ months: [{ month: '2026-06', due: 7, undelivered: 0, later: 0, kept: 0 }] }));
      }),
    );
    const dialog = await open();
    expect(await within(dialog).findByText('Counting what would be deleted…')).toBeInTheDocument();
    expect(within(dialog).queryByText(/12,480/)).not.toBeInTheDocument();
    await userEvent.type(within(dialog).getByRole('textbox', { name: 'Why it is released' }), 'Case closed');
    expect(within(dialog).getByRole('button', { name: /^Release the hold/ })).toBeDisabled();

    await waitFor(() => expect(answer).toBeDefined());
    answer?.();
    expect(await within(dialog).findByRole('button', { name: /^Release and delete 7 records/ })).toBeEnabled();
  });

  it('shows no count from before when the new one failed', async () => {
    renderAppAt(ONE);
    expect(await screen.findByText(/12,792 records/)).toBeInTheDocument();
    server.use(
      http.get('*/api/v1/legal-holds/:id/release-preview', () => problem('internal', 500, 'The database is busy.')),
    );
    const dialog = await open();
    expect(await within(dialog).findByText('The database is busy.')).toBeInTheDocument();
    expect(within(dialog).queryByText(/12,480/)).not.toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: /^Release an unknown number of records/ })).toBeInTheDocument();
  });

  it.each(['P90D', '7776000s', '90 d'])('shows the retention %s as it is, never as for ever', async (written) => {
    const kept = retention({ retention: written });
    serve({
      kept,
      preview: frees({
        retention: kept,
        months: [{ month: '2026-06', due: 0, undelivered: 0, later: 40, kept: 0 }],
      }),
    });
    renderAppAt(ONE);
    const dialog = await open();
    expect(await within(dialog).findByText(`40 records go on reaching ${written}.`)).toBeInTheDocument();
    expect(dialog).not.toHaveTextContent('for ever');
  });

  it('asks once more, quietly, when another count still runs', async () => {
    let asked = 0;
    server.use(
      http.post('*/api/v1/legal-holds/preview', () => {
        asked += 1;
        return asked === 1
          ? problem('heavy-limit', 429, 'You already have 1 legal hold previews running.')
          : HttpResponse.json({ rows: 3, atLeast: false, months: [{ month: '2026-06', rows: 3 }] });
      }),
    );
    renderAppAt('/admin/legal-holds/new?user=alice');
    expect(await screen.findByText('3 records', undefined, { timeout: 9000 })).toBeInTheDocument();
    expect(asked).toBe(2);
  }, 12_000);
});

describe('placing', () => {
  it('counts what it would keep, holds whole days, and opens the hold', async () => {
    let sent: unknown;
    server.use(
      http.post('*/api/v1/legal-holds', async ({ request }) => {
        sent = await request.json();
        return HttpResponse.json({ hold: hold(), covers: { rows: 1204, atLeast: false } }, { status: 201 });
      }),
    );
    renderAppAt(
      '/admin/legal-holds/new?user=jonas.weber&clusterId=c1&from=2026-06-01T10:00:00Z&to=2026-06-30T10:00:00Z',
    );
    expect(await screen.findByText('1,204 records')).toBeInTheDocument();
    expect(screen.getByText('From 2026-06-01 00:00:00Z to 2026-06-30 23:59:59Z')).toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Place hold' }));
    expect(await screen.findByText('Say why, such as the name of the case.')).toBeInTheDocument();
    expect(sent).toBeUndefined();
    await userEvent.type(screen.getByRole('textbox', { name: 'Why' }), 'Case 7');
    await userEvent.click(screen.getByRole('button', { name: 'Place hold' }));

    expect(await screen.findByRole('heading', { level: 1, name: /Payment dispute/ })).toBeInTheDocument();
    expect(sent).toEqual({
      reason: 'Case 7',
      records: {
        from: '2026-06-01T00:00:00.000Z',
        to: '2026-06-30T23:59:59.999999Z',
        clusterId: 'c1',
        username: 'jonas.weber',
      },
    });
  });

  it('does not place a hold on nothing in particular', async () => {
    renderAppAt('/admin/legal-holds/new');
    await userEvent.type(await screen.findByRole('textbox', { name: 'Why' }), 'Case 7');
    await userEvent.click(screen.getByRole('button', { name: 'Place hold' }));
    expect(await screen.findByText(/Choose at least one/)).toBeInTheDocument();
  });

  it('says in words why the server refuses it now', async () => {
    server.use(http.post('*/api/v1/legal-holds', () => problem('legal-hold-busy', 409, 'Try again in a moment.')));
    renderAppAt('/admin/legal-holds/new?user=alice');
    await userEvent.type(await screen.findByRole('textbox', { name: 'Why' }), 'Case 7');
    await userEvent.click(screen.getByRole('button', { name: 'Place hold' }));
    expect(await screen.findByText('Old records are being deleted')).toBeInTheDocument();
    expect(screen.getByText('Try again in a moment.')).toBeInTheDocument();
  });
});
