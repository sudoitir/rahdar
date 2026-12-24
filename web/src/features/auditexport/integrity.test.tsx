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
import type { Chain, Check } from './api.ts';
import { broken, chain, check, entryTime, HEAD_HASH, incomplete, running, whole } from './fixtures.ts';

const AT = '/admin?tab=integrity';
const LIMIT = /Compared with no saved head/;

interface World {
  standing?: Chain;
  checks?: Check[];
  permissions?: string[];
  outcome?: 'RUN' | 'HOLD' | 'DENY';
  waiting?: boolean;
}

/** Turns or starts nothing by itself; `sent` has the bodies of what was asked, by path. */
function serve({
  standing = chain(),
  checks = [check(1)],
  permissions = ['audit:chain', 'user:admin'],
  outcome = 'RUN',
  waiting = false,
}: World = {}) {
  const sent: Record<string, unknown> = {};
  const note = async (path: string, request: Request) => {
    sent[path] = (await request.text()) || true;
  };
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
    http.get('*/api/v1/audit-chain', () => HttpResponse.json(standing)),
    http.get('*/api/v1/audit-chain/verifications', () =>
      HttpResponse.json({ data: checks, pageSize: 100, hasNext: false, next: null }),
    ),
    http.get('*/api/v1/audit-chain/entries', ({ request }) => {
      const entry = Number(new URL(request.url).searchParams.get('cursor')) - 1;
      const at = entryTime(entry, standing.firstEntry, standing.headEntry);
      return HttpResponse.json({
        data: [{ entry, kind: 'EVENT', auditEventId: entry, at, hash: HEAD_HASH, previousHash: HEAD_HASH }],
      });
    }),
    http.get('*/api/v1/operations', () =>
      HttpResponse.json({
        data: waiting ? [{ id: 'd8', username: 'marek.nowak', askedAt: '2026-12-18T13:12:00Z' }] : [],
      }),
    ),
    http.post('*/api/v1/operations/types/audit-chain.stop/preview', () =>
      HttpResponse.json(plan({ type: 'audit-chain.stop', outcome })),
    ),
    http.post('*/api/v1/audit-chain/start', async ({ request }) => {
      await note('start', request);
      return HttpResponse.json(chain());
    }),
    http.post('*/api/v1/audit-chain/stop', async ({ request }) => {
      await note('stop', request);
      return HttpResponse.json(chain({ running: false }));
    }),
    http.post('*/api/v1/audit-chain/verifications', async ({ request }) => {
      await note('check', request);
      return HttpResponse.json(running(), { status: 201 });
    }),
    http.post('*/api/v1/audit-chain/verifications/:id/cancel', async ({ request, params }) => {
      await note(`cancel ${params.id}`, request);
      return HttpResponse.json(check(90, { status: 'CANCELLED' }));
    }),
  );
  return sent;
}

beforeEach(() => setDisplayZone('UTC'));
afterEach(() => {
  setDisplayZone('auto');
  act(() => notifications.clean());
});

describe('what the last check said', () => {
  it('says how far it reaches when retention took the rest, and what no check shows without a saved head', async () => {
    serve();
    renderAppAt(AT);
    expect(await screen.findByText('Every record that can be checked matches the chain')).toBeInTheDocument();
    expect(screen.getByText(/Older ones were deleted by retention/)).toBeInTheDocument();
    expect(screen.getByText(/110 entries added since, not checked/)).toHaveTextContent('As of 2026-12-18 09:02:00Z');
    expect(screen.getByText(LIMIT)).toBeInTheDocument();
    expect(screen.queryByText('Every record matches the chain')).not.toBeInTheDocument();
    expect(await screen.findByRole('figure', { name: 'The audit trail in time' })).toBeInTheDocument();
  });

  it('keeps the whole trail apart from that, and says what a saved head adds', async () => {
    serve({ standing: chain({ firstEntry: 1, headEntry: 36_071 }), checks: [whole()] });
    renderAppAt(AT);
    expect(await screen.findByText('Every record matches the chain')).toBeInTheDocument();
    expect(screen.getByText(/1 saved head matches: up to it/)).toBeInTheDocument();
    expect(screen.queryByText(LIMIT)).not.toBeInTheDocument();
    expect(screen.queryByText(/added since/)).not.toBeInTheDocument();
  });

  it('lists what could not be checked, each with what to do', async () => {
    serve({ checks: [incomplete()] });
    renderAppAt(AT);
    expect(await screen.findByText('Part of the trail could not be checked')).toBeInTheDocument();
    const found = within(screen.getByRole('list', { name: 'What was found' })).getAllByRole('listitem');
    expect(found.map((one) => one.textContent)).toEqual([
      expect.stringMatching(/^At least 214 records were deleted before.*never be proven/),
      expect.stringMatching(/^38 records have no entry yet.*Check again/),
      expect.stringMatching(/^For 1 record nobody can say/),
      expect.stringMatching(/^1 saved head is older.*newer one/),
    ]);
  });

  it('names the first finding, how many there are, and the steps, without a word of comfort', async () => {
    serve({ checks: [broken()] });
    renderAppAt(AT);
    expect(await screen.findByText('3 things do not match')).toBeInTheDocument();
    const found = screen.getByRole('list', { name: 'What was found' });
    expect(found).toHaveTextContent('Audit record 90412 of entry 31477 was deleted');
    expect(found).toHaveTextContent('The first of 3.');
    expect(found).toHaveTextContent('Copy the database before anything else changes it');
    expect(screen.queryByText(/^Every record/)).not.toBeInTheDocument();
  });

  it('does not take a saved head that differs for proof of a rewrite', async () => {
    const finding = {
      code: 'HEAD_DIFFERS',
      entry: 45_020,
      auditEventId: null,
      text: 'Entry 45020 does not have the hash of the head that was given.',
    };
    serve({ checks: [broken({ findings: 1, finding: finding as Check['finding'] })] });
    renderAppAt(AT);
    const found = await screen.findByRole('list', { name: 'What was found' });
    expect(found).toHaveTextContent('Entry 45020 does not have the hash of the head that was given.');
    expect(found).toHaveTextContent('Make sure that the saved head is of this installation');
    expect(screen.queryByText(/written anew/)).not.toBeInTheDocument();
  });

  it('says that one of two records with the same id was added', async () => {
    const finding = {
      code: 'RECORD_REPEATED',
      entry: 31_477,
      auditEventId: 90_412,
      text: 'More than one has the id 90412.',
    };
    serve({ checks: [broken({ findings: 1, finding: finding as Check['finding'] })] });
    renderAppAt(AT);
    const found = await screen.findByRole('list', { name: 'What was found' });
    expect(found).toHaveTextContent('Compare every audit record with the id 90412 with a backup');
    expect(found).toHaveTextContent('one of them was added');
  });

  it('does not let a later check hide an earlier finding', async () => {
    serve({ checks: [check(2), broken()] });
    renderAppAt(AT);
    expect(await screen.findByText('An earlier check found something')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('link', { name: 'View that check' }));
    expect(await screen.findByText('3 things do not match')).toBeInTheDocument();
    expect(screen.getByText('This is an earlier check')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('link', { name: 'Show the latest' }));
    expect(await screen.findByText(/^Every record that can be checked/)).toBeInTheDocument();
  });

  it('takes a check that did not finish for no verdict', async () => {
    serve({ checks: [check(3, { status: 'FAILED' }), check(4, { status: 'CANCELLED' })] });
    renderAppAt(AT);
    expect(await screen.findByText('Not checked yet')).toBeInTheDocument();
    expect(screen.getByText('The last check did not finish')).toBeInTheDocument();
  });

  it('shows nothing of the chain when it could not be read', async () => {
    serve();
    server.use(
      http.get('*/api/v1/audit-chain', () =>
        HttpResponse.json(
          { type: 'about:blank', title: 'Error', status: 500, detail: 'The database is busy.' },
          { status: 500, headers: { 'Content-Type': 'application/problem+json' } },
        ),
      ),
    );
    renderAppAt(AT);
    expect(await screen.findByText('The database is busy.', undefined, { timeout: 9000 })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Turn on the audit chain' })).not.toBeInTheDocument();
    expect(screen.queryByText(/^Every record/)).not.toBeInTheDocument();
  }, 12_000);
});

describe('checking', () => {
  it('starts one', async () => {
    const sent = serve();
    renderAppAt(AT);
    await screen.findByText(/^Every record/);
    await userEvent.click(screen.getByRole('button', { name: 'Check now' }));
    await waitFor(() => expect(sent.check).toBe('{"heads":[]}'));
  });

  it('shows whose check runs and how far it is, beside the last verdict, and lets nobody start another', async () => {
    const sent = serve({ checks: [running(), check(1)] });
    renderAppAt(AT);
    expect(await screen.findByText('amira.haddad is checking the trail')).toBeInTheDocument();
    expect(screen.getByText(/14,500 of 36,181 entries read/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Check now' })).toBeDisabled();
    expect(screen.getByText(/^Every record that can be checked/)).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Cancel this check' }));
    await waitFor(() => expect(sent[`cancel ${running().id}`]).toBeDefined());
  });

  it('compares with saved heads, as they were copied, and says which line is wrong', async () => {
    const sent = serve();
    renderAppAt(AT);
    await screen.findByText(/^Every record/);
    await userEvent.click(screen.getByRole('button', { name: 'Compare with a saved head…' }));
    const dialog = await screen.findByRole('dialog', { name: 'Compare with a saved head' });
    const field = within(dialog).getByRole('textbox', { name: 'Saved heads' });
    await userEvent.type(field, `48211 ${HEAD_HASH}\n45020 9f3c`);
    await userEvent.click(within(dialog).getByRole('button', { name: 'Check and compare' }));
    expect(within(dialog).getByText(/Line 2 needs the whole hash/)).toBeInTheDocument();
    expect(field).toHaveFocus();
    expect(sent.check).toBeUndefined();
    await userEvent.clear(field);
    await userEvent.type(field, `48211 ${HEAD_HASH}`);
    await userEvent.click(within(dialog).getByRole('button', { name: 'Check and compare' }));
    await waitFor(() => expect(sent.check).toBe(JSON.stringify({ heads: [{ entry: 48_211, hash: HEAD_HASH }] })));
  });
});

describe('the chain', () => {
  it('says before it is on what it shows, what not and what it costs, then turns it on', async () => {
    const sent = serve({
      standing: chain({ running: false, switchedAt: null, switchedBy: null, headEntry: 0, firstEntry: 1 }),
      checks: [],
    });
    renderAppAt(AT);
    expect(await screen.findByText(/Nobody can prove yet/)).toBeInTheDocument();
    for (const name of ['It shows', 'It does not show', 'It costs']) {
      expect(screen.getByRole('region', { name })).toBeInTheDocument();
    }
    expect(screen.queryByRole('button', { name: 'Check now' })).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Turn on the audit chain' }));
    await waitFor(() => expect(sent.start).toBeDefined());
  });

  it.each([
    ['off', { running: false, switchedBy: 'marek.nowak' }, 'The audit chain is off'],
    ['failing', { failures: 41, waitingSince: '2026-12-17T22:14:00Z' }, 'Records cannot be added to the chain'],
    ['behind', { waitingSince: '2020-01-01T00:00:00Z' }, 'The chain is behind'],
  ])('says when it is %s, whatever the last check said', async (_, over, title) => {
    serve({ standing: chain(over) });
    renderAppAt(AT);
    expect(await screen.findByText(title)).toBeInTheDocument();
  });

  it('is turned off from the keyboard alone, by holding', async () => {
    const sent = serve();
    renderAppAt(AT);
    const button = await screen.findByRole('button', { name: 'Turn off…' });
    button.focus();
    await userEvent.keyboard('{Enter}');
    const dialog = await screen.findByRole('dialog', { name: 'Turn the audit chain off?' });
    expect(dialog).toHaveTextContent('can never be proven');
    const confirm = await within(dialog).findByRole('button', { name: /^Turn the chain off/ });
    await waitFor(() => expect(confirm).toBeEnabled());
    await holdByKeyboard(confirm);
    await waitFor(() => expect(sent.stop).toBeDefined());
  });

  it('is not turned off while a tool receives the audit trail, and says so before anybody holds', async () => {
    serve();
    const detail = 'Audit destinations receive the entries of the chain. Delete them before you turn it off.';
    server.use(
      http.post('*/api/v1/operations/types/audit-chain.stop/preview', () =>
        HttpResponse.json(
          { type: 'https://rahdar.dev/problems/audit-chain-needed', title: 'Needed', status: 409, detail },
          { status: 409 },
        ),
      ),
    );
    renderAppAt(AT);
    await userEvent.click(await screen.findByRole('button', { name: 'Turn off…' }));
    const dialog = await screen.findByRole('dialog', { name: 'Turn the audit chain off?' });
    expect(await within(dialog).findByText(/Delete them before you turn it off/)).toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: /turn the chain off/i })).toBeDisabled();
  });

  it('asks a second person when a policy wants one, and shows the request', async () => {
    serve({ outcome: 'HOLD' });
    server.use(
      http.post('*/api/v1/audit-chain/stop', () =>
        HttpResponse.json(
          { heldOperation: { id: 'd8', summary: 'Turn it off', expiresAt: '2099-01-01T00:00:00Z', link: '' } },
          { status: 202, headers: { 'X-Rahdar-Held-Operation': 'd8' } },
        ),
      ),
    );
    renderAppAt(AT);
    await userEvent.click(await screen.findByRole('button', { name: 'Turn off…' }));
    const dialog = await screen.findByRole('dialog', { name: 'Turn the audit chain off?' });
    const confirm = await within(dialog).findByRole('button', { name: /^Ask to turn the chain off/ });
    expect(dialog).toHaveTextContent('A second person must approve it first.');
    server.use(
      http.get('*/api/v1/operations', () =>
        HttpResponse.json({ data: [{ id: 'd8', username: 'marek.nowak', askedAt: '2026-12-18T13:12:00Z' }] }),
      ),
    );
    await holdButton(confirm);
    expect(await screen.findByText('Turning it off waits for a second person')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Turn off…' })).not.toBeInTheDocument();
  });

  it('explains itself without the permission', async () => {
    serve({ permissions: ['user:admin'] });
    renderAppAt(AT);
    expect(await screen.findByText('You cannot see the integrity of the audit trail')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Check now' })).toBeDisabled();
  });

  it('tells nobody of legal holds who may not know of them', async () => {
    serve();
    renderAppAt(AT);
    const picture = await screen.findByRole('figure', { name: 'The audit trail in time' });
    expect(picture).not.toHaveTextContent(/held|hold/i);
  });

  it('says which plugin keeps a chain too, and leads to it, until it handed over', async () => {
    serve({ permissions: ['audit:chain', 'audit:forward', 'audit:hold', 'user:admin'] });
    const kept = { pluginId: 'acme-trail', startedAt: null, doneAt: null, outlook: null };
    server.use(
      http.get('*/api/v1/audit-hand-overs', () =>
        HttpResponse.json(paged([kept, { ...kept, pluginId: 'acme-old', doneAt: '2026-12-18T13:12:00Z' }])),
      ),
    );
    renderAppAt(AT);
    expect(await screen.findByText('acme-trail keeps an audit chain too')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open the plugin' })).toHaveAttribute(
      'href',
      '/admin?tab=plugins&plugin=acme-trail',
    );
    expect(screen.queryByText(/acme-old/)).not.toBeInTheDocument();
  });
});
