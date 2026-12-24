import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { notifications } from '@mantine/notifications';

import { paged } from '../../kernel/api/paging.ts';
import { setDisplayZone } from '../../kernel/time/timezone.ts';
import { holding } from '../../test/access.ts';
import { holdButton, holdByKeyboard } from '../../test/hold.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import {
  adviceFor,
  causeOf,
  causeText,
  leadOf,
  movesAway,
  problemOf,
  stateOf,
  usedUp,
  valuesOf,
} from './destinations.ts';
import type { Destination, DestinationRequest, TestResult } from './destinationsApi.ts';
import { chain, destination, DESTINATION_ID, elastic, syslog, TROUBLE, webhook } from './fixtures.ts';

const LIST = '/admin?tab=destinations';
const ONE = `/admin/audit-destinations/${DESTINATION_ID}`;
const NEW = '/admin/audit-destinations/new';
const NOW = Date.parse('2026-12-18T14:07:20Z');
const pem = (body: string) => `-----BEGIN CERTIFICATE-----\n${body}\n-----END CERTIFICATE-----`;
const HELD_ID = '0198c1a0-0000-7000-8000-0000000000d9';

interface World {
  all?: Destination[];
  one?: Destination;
  permissions?: string[];
  chainOn?: boolean;
  tested?: TestResult;
  /** Every change waits for a second person. */
  held?: boolean;
  refusal?: { status: number; slug: string; detail: string };
  waiting?: string;
}

/** Answers for the destinations; `sent` has what was asked for, by method and path. */
function serve({
  all = [destination(), syslog(), webhook(), elastic()],
  one = all[0] ?? destination(),
  permissions = ['audit:forward', 'audit:chain', 'user:admin'],
  chainOn = true,
  tested = { sent: true, reason: null, message: null },
  held = false,
  refusal,
  waiting,
}: World = {}) {
  const sent: Record<string, unknown> = {};
  const change = async (request: Request, answer: () => Response) => {
    const path = new URL(request.url).pathname.replace('/api/v1/audit-destinations', '').replace(`/${one.id}`, '/one');
    const text = await request.text();
    sent[`${request.method} ${path}`] = text ? JSON.parse(text) : true;
    if (refusal) {
      const { slug, ...rest } = refusal;
      return HttpResponse.json({ type: `https://rahdar.dev/problems/${slug}`, title: slug, ...rest }, rest);
    }
    if (!held) return answer();
    return HttpResponse.json(
      { operation: { id: HELD_ID, summary: 'The change' } },
      { status: 202, headers: { 'X-Rahdar-Held-Operation': HELD_ID } },
    );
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
    http.get('*/api/v1/gate/status', () =>
      HttpResponse.json({ armed: held, providerId: held ? 'builtin' : null, breakGlass: false, enforcing: held }),
    ),
    http.get('*/api/v1/audit-chain', () => HttpResponse.json(chain({ running: chainOn }))),
    http.get('*/api/v1/operations', () =>
      HttpResponse.json({
        data: waiting
          ? [
              {
                id: HELD_ID,
                type: 'audit-destination.delete',
                summary: waiting,
                username: 'marek.nowak',
                askedAt: '2026-12-18T13:12:00Z',
              },
              {
                id: 'x',
                type: 'subscription.purge',
                summary: 'Purge orders',
                username: 'a',
                askedAt: '2026-12-18T13:12:00Z',
              },
            ]
          : [],
      }),
    ),
    http.get('*/api/v1/audit-destinations', () => HttpResponse.json(paged(all))),
    http.get('*/api/v1/audit-destinations/:id', () => HttpResponse.json(one)),
    http.post('*/api/v1/audit-destinations', ({ request }) =>
      change(request, () => HttpResponse.json(one, { status: 201 })),
    ),
    http.put('*/api/v1/audit-destinations/:id', ({ request }) => change(request, () => HttpResponse.json(one))),
    http.delete('*/api/v1/audit-destinations/:id', ({ request }) =>
      change(request, () => new HttpResponse(null, { status: 204 })),
    ),
    http.post('*/api/v1/audit-destinations/:id/skip', ({ request }) => change(request, () => HttpResponse.json(one))),
    http.post('*/api/v1/audit-destinations/:id/resend', ({ request }) => change(request, () => HttpResponse.json(one))),
    http.post('*/api/v1/audit-destinations/:id/test', () => {
      sent.tests = ((sent.tests as number | undefined) ?? 0) + 1;
      return HttpResponse.json(tested);
    }),
  );
  return sent;
}

const field = (name: string) => screen.findByRole('textbox', { name });
const press = async (name: string | RegExp) => userEvent.click(await screen.findByRole('button', { name }));

beforeEach(() => {
  setDisplayZone('UTC');
  vi.spyOn(Date, 'now').mockReturnValue(NOW);
});
afterEach(() => {
  vi.restoreAllMocks();
  setDisplayZone('auto');
  act(() => notifications.clean());
});

describe('the list', () => {
  it('says in one line that all is well', async () => {
    serve();
    renderAppAt(LIST);
    expect(await screen.findByText('All 4 destinations are up to date.')).toBeInTheDocument();
    const rows = within(screen.getByRole('list', { name: 'Destinations' })).getAllByRole('listitem');
    expect(rows).toHaveLength(4);
    expect(screen.getByText(/^Last written/)).toHaveTextContent('6m ago');
  });

  it('puts what is behind first, with why, how much, and when the first record is lost', async () => {
    serve({ all: [syslog(), destination({ delivery: TROUBLE.nearlyLost })] });
    renderAppAt(LIST);
    expect(await screen.findByText(/1 of 2 destinations is not up to date/)).toHaveTextContent(
      'The first record is lost at 2026-12-24 08:10:00Z.',
    );
    const [first] = within(screen.getByRole('list', { name: 'Destinations' })).getAllByRole('listitem');
    expect(first).toHaveTextContent('splunk-security');
    expect(first).toHaveTextContent('Not delivering');
    expect(first).toHaveTextContent('The receiver answered 401.');
    expect(first).toHaveTextContent('26,834 entries waiting');
    expect(first).toHaveTextContent('Waiting for 84d');
    expect(first).toHaveTextContent('Lost in 5d');
  });

  it('offers the first one, and says what it is for', async () => {
    serve({ all: [] });
    renderAppAt(LIST);
    expect(await screen.findByText('The audit trail stays here')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Add a destination' })).toHaveAttribute('href', NEW);
  });

  it('adds no more than there may be, and says so', async () => {
    serve({ all: Array.from({ length: 20 }, (_, i) => syslog({ id: String(i), name: `syslog-${i}` })) });
    renderAppAt(LIST);
    await screen.findByText('All 20 destinations are up to date.');
    expect(screen.getByRole('button', { name: 'Add a destination' })).toBeDisabled();
    await userEvent.click(screen.getByRole('button', { name: 'Why adding a destination is unavailable' }));
    expect(await screen.findByText(/There are 20 destinations, as many as there can be/)).toBeInTheDocument();
  });

  it('names the permission somebody lacks, and asks for nothing', async () => {
    serve({ permissions: ['user:admin'] });
    renderAppAt(LIST);
    expect(await screen.findByText('You cannot see audit destinations')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Add a destination' })).toBeDisabled();
  });

  it('shows the changes that wait for a second person, and only those of destinations', async () => {
    serve({ waiting: 'Delete audit destination splunk-security' });
    renderAppAt(LIST);
    expect(await screen.findByText(/Delete audit destination splunk-security/)).toHaveTextContent('marek.nowak');
    expect(screen.getByRole('link', { name: 'View request' })).toHaveAttribute('href', `/operations/${HELD_ID}`);
    expect(screen.queryByText(/Purge orders/)).not.toBeInTheDocument();
  });

  it('is where Administration opens for somebody who may only do this', async () => {
    serve({ permissions: ['audit:forward'] });
    renderAppAt('/');
    await waitFor(() => expect(screen.getByRole('link', { name: 'Administration' })).toHaveAttribute('href', LIST));
  });
});

describe('adding one', () => {
  it('says before the first one that it turns the chain on', async () => {
    serve({ all: [], chainOn: false });
    renderAppAt(NEW);
    expect(await screen.findByText('This turns the audit chain on')).toBeInTheDocument();
  });

  it('says that it may, to somebody who cannot see the chain', async () => {
    serve({ all: [], permissions: ['audit:forward'] });
    renderAppAt(NEW);
    expect(await screen.findByText('This turns the audit chain on if it is off')).toBeInTheDocument();
  });

  it('says nothing of the chain when it is on already', async () => {
    serve();
    renderAppAt(NEW);
    await field('Host');
    await waitFor(() => expect(screen.queryByText(/turns the audit chain on/)).not.toBeInTheDocument());
  });

  it('adds Splunk, sends a test and shows that it arrived, without the token anywhere', async () => {
    const sent = serve({ all: [], one: destination() });
    const { container } = renderAppAt(`${NEW}?kind=SPLUNK_HEC`);
    await userEvent.type(await field('Name'), 'splunk-security');
    await userEvent.type(await field('Address'), 'https://splunk.example.com:8088');
    await userEvent.type(screen.getByLabelText('Token'), 'secret-token');
    await press('Add and send a test');
    expect(await screen.findByText('The test record arrived')).toBeInTheDocument();
    expect(sent['POST ']).toEqual({
      name: 'splunk-security',
      kind: 'SPLUNK_HEC',
      enabled: true,
      settings: { url: 'https://splunk.example.com:8088' },
      secrets: { token: 'secret-token' },
    } satisfies DestinationRequest);
    expect(sent.tests).toBe(1);
    expect(container.ownerDocument.body.innerHTML).not.toContain('secret-token');
  });

  it('claims for syslog only that the test was written', async () => {
    serve({ one: syslog({ id: DESTINATION_ID }) });
    renderAppAt(NEW);
    await userEvent.type(await field('Name'), 'syslog-archive');
    await userEvent.type(await field('Host'), 'syslog.example.com');
    await press('Add and send a test');
    expect(await screen.findByText('The test record was written to the connection')).toBeInTheDocument();
    expect(screen.queryByText('The test record arrived')).not.toBeInTheDocument();
  });

  it('keeps what fits when the kind changes, but no secret, and shows what that tool needs', async () => {
    serve();
    renderAppAt(`${NEW}?kind=WEBHOOK`);
    await userEvent.type(await field('Name'), 'soc');
    await press('Generate a key');
    expect(screen.getByLabelText<HTMLInputElement>('Signing key').value).toHaveLength(43);
    await userEvent.click(screen.getByRole('radio', { name: 'Elasticsearch' }));
    await userEvent.type(await field('Index or data stream'), 'security-audit');
    expect(await field('Name')).toHaveValue('soc');
    expect(screen.getByLabelText('API key', { selector: '[type=password]' })).toHaveValue('');
    expect(screen.getByRole('textbox', { name: 'Request for an API key' })).toHaveTextContent('"security-audit"');
  });

  it('has the index template of Elasticsearch created before the key and the first record', async () => {
    serve();
    renderAppAt(`${NEW}?kind=ELASTIC`);
    await userEvent.type(await field('Index or data stream'), 'security-audit');
    const template = screen.getByRole('textbox', { name: 'Request for the index template' });
    const [request, ...body] = (template.textContent ?? '').split('\n');
    expect(request).toBe('PUT /_index_template/security-audit');
    expect(JSON.parse(body.join('\n'))).toEqual({
      index_patterns: ['security-audit'],
      priority: 500,
      template: {
        mappings: {
          properties: {
            body: {
              properties: {
                params: { type: 'flattened', ignore_above: 1024 },
                outcomeDetail: { type: 'object', enabled: false },
              },
            },
          },
        },
      },
    });
    const key = screen.getByRole('textbox', { name: 'Request for an API key' });
    expect(template.compareDocumentPosition(key) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it('gives Splunk another source type when one is wanted, and searches for that one', async () => {
    const sent = serve({ all: [], one: destination() });
    renderAppAt(`${NEW}?kind=SPLUNK_HEC`);
    const search = await screen.findByRole('textbox', { name: 'Search for the records' });
    expect(search).toHaveTextContent('sourcetype="rahdar:audit"');
    await userEvent.type(await field('Source type'), 'two words');
    await press('Add and send a test');
    expect(screen.getByText('Use up to 100 letters, digits and _ : . -')).toBeInTheDocument();
    await userEvent.clear(await field('Source type'));
    await userEvent.type(await field('Source type'), 'soc:audit');
    expect(search).toHaveTextContent('sourcetype="soc:audit"');
    await userEvent.type(await field('Name'), 'splunk-security');
    await userEvent.type(await field('Address'), 'https://splunk.example.com:8088');
    await userEvent.type(screen.getByLabelText('Token'), 'secret-token');
    await press('Add and send a test');
    await waitFor(() => expect(sent['POST ']).toMatchObject({ settings: { sourceType: 'soc:audit' } }));
  });

  it('leads to the first field that is wrong and sends nothing', async () => {
    const sent = serve();
    renderAppAt(NEW);
    await field('Host');
    await press('Add and send a test');
    expect(await field('Name')).toHaveFocus();
    expect(screen.getByText('Enter a host name or an IP address.')).toBeInTheDocument();
    expect(sent).toEqual({});
  });

  it('puts a refusal beside the field it names', async () => {
    serve({ refusal: { status: 400, slug: 'validation', detail: 'settings: The address is not allowed.' } });
    renderAppAt(NEW);
    await userEvent.type(await field('Name'), 'here');
    await userEvent.type(await field('Host'), '127.0.0.1');
    await press('Add and send a test');
    expect(await screen.findByText('The address is not allowed.')).toBeInTheDocument();
    expect(await field('Host')).toHaveFocus();
  });

  it('says that a name is taken, and that the upgrade is not finished', async () => {
    serve({ refusal: { status: 409, slug: 'duplicate-audit-destination-name', detail: 'taken' } });
    renderAppAt(NEW);
    await userEvent.type(await field('Name'), 'syslog-archive');
    await userEvent.type(await field('Host'), 'syslog.example.com');
    await press('Add and send a test');
    expect(await screen.findByText('Another destination has this name.')).toBeInTheDocument();
    serve({ refusal: { status: 409, slug: 'audit-destination-releases-differ', detail: '2026.11.4 still runs.' } });
    await userEvent.type(await field('Name'), '-2');
    await press('Add and send a test');
    expect(await screen.findByText('The upgrade is not finished')).toBeInTheDocument();
    expect(screen.getByText('2026.11.4 still runs.')).toBeInTheDocument();
  });

  it('goes back to the list when it waits for a second person', async () => {
    const sent = serve({ held: true });
    renderAppAt(NEW);
    await userEvent.type(await field('Name'), 'syslog-archive');
    await userEvent.type(await field('Host'), 'syslog.example.com');
    await press('Add, or ask for approval');
    expect(await screen.findByRole('list', { name: 'Destinations' })).toBeInTheDocument();
    expect(sent.tests).toBeUndefined();
  });
});

describe('changing one', () => {
  const EDIT = `${ONE}/edit`;

  it('keeps what is stored when only the name changes, and never shows it', async () => {
    const sent = serve({ one: webhook({ id: DESTINATION_ID }) });
    renderAppAt(EDIT);
    expect(await screen.findByLabelText('Signing key')).toHaveValue('');
    expect(await field('Address')).toHaveValue('https://hooks.example.com');
    expect(screen.queryByRole('radio', { name: 'Splunk' })).not.toBeInTheDocument();
    await userEvent.type(await field('Name'), '-2');
    await press('Save');
    await waitFor(() =>
      expect(sent['PUT /one']).toEqual({
        name: 'soc-webhook-2',
        kind: 'WEBHOOK',
        enabled: true,
        settings: { url: 'https://hooks.example.com' },
      }),
    );
    expect(sent.tests).toBeUndefined();
  });

  it('asks for the secret and the path again when the host changes, and then sends a test', async () => {
    const sent = serve({ one: webhook({ id: DESTINATION_ID }) });
    renderAppAt(EDIT);
    const address = await field('Address');
    await userEvent.clear(address);
    await userEvent.type(address, 'https://other.example.com');
    await press('Save');
    expect(screen.getByText('Enter the whole address with its path, or end it with / for none.')).toBeInTheDocument();
    expect(screen.getByText('Enter the signing key, or generate one.')).toBeInTheDocument();
    expect(sent).toEqual({});
    await userEvent.type(address, '/audit');
    await userEvent.type(screen.getByLabelText('Signing key'), 'another key');
    await press('Save');
    await waitFor(() => expect(sent.tests).toBe(1));
    expect(sent['PUT /one']).toMatchObject({
      settings: { url: 'https://other.example.com/audit' },
      secrets: { signingKey: 'another key' },
    });
  });

  it.each(['/audit', '/'])('asks for the secret again when %s is entered after the same host', async (path) => {
    const sent = serve({ one: webhook({ id: DESTINATION_ID }) });
    renderAppAt(EDIT);
    await userEvent.type(await field('Address'), path);
    expect(screen.getByText(/^Enter it again: the stored one was given for/)).toBeInTheDocument();
    await press('Save');
    expect(screen.getByText('Enter the signing key, or generate one.')).toBeInTheDocument();
    expect(sent).toEqual({});
    await userEvent.type(screen.getByLabelText('Signing key'), 'another key');
    await press('Save');
    await waitFor(() =>
      expect(sent['PUT /one']).toMatchObject({
        settings: { url: `https://hooks.example.com${path}` },
        secrets: { signingKey: 'another key' },
      }),
    );
  });

  it('refuses a private key beside the field and sends nothing', async () => {
    const sent = serve({ one: webhook({ id: DESTINATION_ID }) });
    renderAppAt(EDIT);
    await userEvent.click(await field('Certificate of a private authority'));
    await userEvent.paste(`${pem('MIIB')}\n-----BEGIN PRIVATE KEY-----\nMIIE\n-----END PRIVATE KEY-----`);
    await userEvent.type(screen.getByLabelText('Signing key'), 'another key');
    await press('Save');
    expect(await field('Certificate of a private authority')).toHaveAccessibleDescription(/This holds a private key/);
    expect(sent).toEqual({});
  });

  it('keeps the source type that searches in Splunk use, and does not let it be emptied', async () => {
    const settings = { url: 'https://splunk.example.com:8088', sourceType: 'soc:audit' };
    const sent = serve({ one: destination({ settings }) });
    renderAppAt(EDIT);
    expect(await field('Source type')).toHaveValue('soc:audit');
    await userEvent.clear(await field('Source type'));
    await press('Save');
    expect(screen.getByText('Enter the source type.')).toBeInTheDocument();
    expect(sent).toEqual({});
    await userEvent.type(await field('Source type'), 'soc:audit');
    await userEvent.type(await field('Name'), '-2');
    await press('Save');
    await waitFor(() => expect(sent['PUT /one']).toMatchObject({ settings }));
  });

  it('asks before what was typed is lost', async () => {
    serve();
    renderAppAt(EDIT);
    await userEvent.type(await field('Name'), 'x');
    await press('Cancel');
    expect(await screen.findByRole('dialog', { name: 'Leave without saving?' })).toBeInTheDocument();
  });
});

describe('one destination', () => {
  it('says why it is behind, what to do, and when it is tried again', async () => {
    serve({ one: destination({ delivery: TROUBLE.unreachable }) });
    renderAppAt(ONE);
    expect(await screen.findByRole('heading', { name: 'Not delivering' })).toBeInTheDocument();
    expect(screen.getByText(/could not be reached/)).toHaveTextContent('Check the host and the port');
    expect(screen.getByText(/Failed 214 times in a row/)).toHaveTextContent('Next try in 3m');
    expect(screen.queryByRole('button', { name: /^Leave entry/ })).not.toBeInTheDocument();
  });

  it('says why a test did not arrive and what to do', async () => {
    serve({ tested: { sent: false, reason: 'CERTIFICATE', message: 'The certificate is not trusted.' } });
    renderAppAt(ONE);
    await press('Send a test');
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('The test record did not arrive');
    expect(alert).toHaveTextContent('The certificate has to name splunk.example.com.');
  });

  it('says that no test was sent when the destination changed at the same moment', async () => {
    serve();
    server.use(
      http.post('*/api/v1/audit-destinations/:id/test', () =>
        HttpResponse.json(
          { type: 'https://rahdar.dev/problems/stale-preview', title: 'The preview is stale', detail: 'Changed.' },
          { status: 412 },
        ),
      ),
    );
    renderAppAt(ONE);
    await press('Send a test');
    expect(await screen.findByText('No test record was sent')).toBeInTheDocument();
    expect(screen.getByText(/was changed at the same moment/)).toBeInTheDocument();
  });

  it.each([
    [401, 'The token is wrong or disabled'],
    [403, 'may not write to its index'],
    [429, 'The receiver has too much to do'],
    [503, 'The receiver has a problem of its own'],
  ])('blames no entry and offers to leave none out after %i', async (status, advice) => {
    const lastError = `REFUSED at entry 46903: The receiver answered ${status}.`;
    serve({ one: destination({ delivery: { ...TROUBLE.unreachable, lastError } }) });
    renderAppAt(ONE);
    expect(await screen.findByRole('heading', { name: 'Not delivering' })).toBeInTheDocument();
    expect(screen.getByText(new RegExp(`answered ${status}`))).toHaveTextContent(advice);
    expect(screen.queryByText(/refuses entry|46903/)).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^Leave entry/ })).not.toBeInTheDocument();
  });

  it('leaves out the refused entry by its number, with the keyboard alone', async () => {
    const sent = serve({ one: elastic({ id: DESTINATION_ID, delivery: TROUBLE.refused }) });
    renderAppAt(ONE);
    const open = await screen.findByRole('button', { name: 'Leave entry 47881 out…' });
    open.focus();
    await userEvent.keyboard('{Enter}');
    const dialog = await screen.findByRole('dialog', { name: 'Leave entry 47881 out?' });
    await userEvent.click(within(dialog).getByRole('button', { name: 'Leave entry 47881 out' }));
    expect(sent).toEqual({});
    await holdByKeyboard(within(dialog).getByRole('button', { name: 'Leave entry 47881 out' }));
    await waitFor(() => expect(sent['POST /one/skip']).toEqual({ entry: 47_881 }));
  });

  it('says that the entry is accepted by now instead of leaving out another', async () => {
    serve({
      one: elastic({ id: DESTINATION_ID, delivery: TROUBLE.refused }),
      refusal: { status: 409, slug: 'audit-entry-not-refused', detail: 'Entry 47881 is not refused now.' },
    });
    renderAppAt(ONE);
    await press('Leave entry 47881 out…');
    await holdButton(await screen.findByRole('button', { name: 'Leave entry 47881 out' }));
    expect(await screen.findByText('It no longer refuses this entry')).toBeInTheDocument();
  });

  describe('sending again from a date', () => {
    const PREVIEW = { firstEntry: 42_900, firstAt: '2026-12-15T00:00:12Z', entries: 5_312, complete: true };
    const previews = (answer: () => Response) => {
      const asked: (string | null)[] = [];
      server.use(
        http.get('*/api/v1/audit-destinations/:id/resend', ({ request }) => {
          asked.push(new URL(request.url).searchParams.get('from'));
          return answer();
        }),
        http.post('*/api/v1/audit-destinations/:id/resend', async ({ request }) => {
          asked.push(JSON.stringify(await request.json()));
          return HttpResponse.json(destination());
        }),
      );
      return asked;
    };
    const open = async () => {
      (await screen.findByRole('button', { name: 'Send again from a date…' })).focus();
      await userEvent.keyboard('{Enter}');
      return screen.findByRole('dialog', { name: 'Send records to splunk-security again?' });
    };
    const choose = async (dialog: HTMLElement) => {
      within(dialog)
        .getByRole('button', { name: /^Written from/ })
        .focus();
      await userEvent.keyboard('{Enter}');
      (await screen.findByRole('button', { name: '15 December 2026' })).focus();
      await userEvent.keyboard('{Enter}');
      screen.getByRole('button', { name: 'Use this time' }).focus();
      await userEvent.keyboard('{Enter}');
    };

    it('says how much that is before it can be sent, with the keyboard alone', async () => {
      serve();
      const asked = previews(() => HttpResponse.json(PREVIEW));
      renderAppAt(ONE);
      const dialog = await open();
      expect(dialog).toHaveTextContent('Choose a time to see how many entries that is.');
      expect(dialog).toHaveTextContent('New records wait until these have arrived.');
      expect(dialog).toHaveTextContent('does not compare number and hash then has them twice');
      expect(within(dialog).getByRole('button', { name: 'Send again' })).toBeDisabled();
      expect(asked).toEqual([]);
      await choose(dialog);
      expect(await within(dialog).findByText(/^5,312 entries\. The first is 42900/)).toHaveTextContent(
        '2026-12-15 00:00:12Z',
      );
      expect(dialog).not.toHaveTextContent('There may have been more');
      expect(asked).toEqual(['2026-12-15T00:00:00.000Z']);
      await holdByKeyboard(within(dialog).getByRole('button', { name: 'Send 5,312 entries again' }));
      await waitFor(() => expect(asked.at(-1)).toBe('{"from":"2026-12-15T00:00:00.000Z"}'));
      await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    });

    it('says when there may have been older ones, whether retention removed them or the chain began later', async () => {
      serve();
      previews(() => HttpResponse.json({ ...PREVIEW, complete: false }));
      renderAppAt(ONE);
      const dialog = await open();
      await choose(dialog);
      expect(
        await within(dialog).findByText('There may have been more: nothing older is kept to send.'),
      ).toBeInTheDocument();
    });

    it('offers nothing when it has received nothing since then', async () => {
      serve();
      previews(() =>
        HttpResponse.json(
          { type: 'https://rahdar.dev/problems/audit-destination-nothing-to-resend', title: 'Nothing', status: 409 },
          { status: 409 },
        ),
      );
      renderAppAt(ONE);
      const dialog = await open();
      await choose(dialog);
      expect(await within(dialog).findByText(/Choose an earlier time/)).toBeInTheDocument();
      expect(within(dialog).getByRole('button', { name: 'Send again' })).toBeDisabled();
    });

    it('asks a second person when a policy is on', async () => {
      const sent = serve({ held: true });
      server.use(http.get('*/api/v1/audit-destinations/:id/resend', () => HttpResponse.json(PREVIEW)));
      renderAppAt(ONE);
      const dialog = await open();
      expect(dialog).toHaveTextContent('A second person must approve it first.');
      await choose(dialog);
      await holdByKeyboard(await within(dialog).findByRole('button', { name: 'Ask to send 5,312 entries again' }));
      await waitFor(() => expect(sent['POST /one/resend']).toEqual({ from: '2026-12-15T00:00:00.000Z' }));
      await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    });

    it('says that a paused one gets nothing yet, and is not there before anything arrived', async () => {
      serve({ one: destination({ enabled: false }) });
      const { unmount } = renderAppAt(ONE);
      expect(await open()).toHaveTextContent('nothing is sent until you resume it');
      unmount();
      serve({ one: destination({ delivery: { deliveredAt: null } }) });
      renderAppAt(ONE);
      expect(await screen.findByRole('heading', { name: 'Ready for the first record' })).toBeInTheDocument();
      expect(screen.queryByRole('button', { name: /^Send again/ })).not.toBeInTheDocument();
    });
  });

  it('keeps what was read when a refresh fails, and says so', async () => {
    serve();
    renderAppAt(ONE);
    await screen.findByRole('heading', { name: 'Up to date' });
    const failing = () => HttpResponse.json({ type: 'about:blank', title: 'Down', status: 503 }, { status: 503 });
    server.use(
      http.get('*/api/v1/audit-destinations/:id', failing),
      http.post('*/api/v1/audit-destinations/:id/test', failing),
    );
    await press('Send a test');
    expect(await screen.findByText('Not current', undefined, { timeout: 9_000 })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Up to date' })).toBeInTheDocument();
  }, 15_000);

  it('is deleted by holding, with the keyboard alone, and says what is not sent', async () => {
    const sent = serve({ one: destination({ delivery: TROUBLE.unreachable }) });
    renderAppAt(ONE);
    (await screen.findByRole('button', { name: 'Delete…' })).focus();
    await userEvent.keyboard('{Enter}');
    const dialog = await screen.findByRole('dialog', { name: 'Delete splunk-security?' });
    expect(dialog).toHaveTextContent('not the 1,309 entries that wait');
    await holdByKeyboard(within(dialog).getByRole('button', { name: 'Delete destination' }));
    await waitFor(() => expect(sent['DELETE /one']).toBe(true));
    expect(await screen.findByRole('list', { name: 'Destinations' })).toBeInTheDocument();
  });

  it('asks a second person when a policy is on, and stays as it is', async () => {
    const sent = serve({ held: true });
    renderAppAt(ONE);
    await press('Delete…');
    const dialog = await screen.findByRole('dialog', { name: 'Delete splunk-security?' });
    expect(await within(dialog).findByText('A second person must approve it first.')).toBeInTheDocument();
    await holdButton(within(dialog).getByRole('button', { name: 'Ask to delete destination' }));
    await waitFor(() => expect(sent['DELETE /one']).toBe(true));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(screen.getByRole('heading', { name: 'splunk-security' })).toBeInTheDocument();
  });

  it('is paused with everything else unchanged, and says that records do not wait for ever', async () => {
    const sent = serve({ one: webhook({ id: DESTINATION_ID }) });
    renderAppAt(ONE);
    await press('Pause…');
    const dialog = await screen.findByRole('dialog', { name: 'Pause soc-webhook?' });
    expect(dialog).toHaveTextContent('New records wait, but not for ever');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Pause' }));
    await waitFor(() =>
      expect(sent['PUT /one']).toEqual({
        name: 'soc-webhook',
        kind: 'WEBHOOK',
        enabled: false,
        settings: { url: 'https://hooks.example.com' },
      }),
    );
  });

  it('is resumed at once', async () => {
    const sent = serve({ one: destination({ enabled: false }) });
    renderAppAt(ONE);
    await press('Resume');
    await waitFor(() => expect(sent['PUT /one']).toMatchObject({ enabled: true }));
  });
});

describe('what to look for in the tool', () => {
  it('searches Splunk by the source type the destination has', async () => {
    serve({ one: destination({ settings: { url: 'https://splunk.example.com:8088', sourceType: 'soc:audit' } }) });
    renderAppAt(ONE);
    await press('Send a test');
    expect(await screen.findByRole('textbox', { name: 'Search for the test record' })).toHaveTextContent(
      'sourcetype="soc:audit" body.test=true',
    );
  });

  it('names the index template when Elasticsearch refuses an entry', async () => {
    serve({ one: elastic({ id: DESTINATION_ID, delivery: TROUBLE.refused }) });
    renderAppAt(ONE);
    expect(await screen.findByText(/The mapping of audit-trail may not fit/)).toHaveTextContent(
      'Create the index template that Edit shows, then replace the index by a new one',
    );
  });
});

describe('what a destination says about itself', () => {
  it('tells apart what it cannot help from what it can', () => {
    const since = { waitingSince: '2026-12-18T12:00:00Z' };
    expect(stateOf(destination(), NOW)).toBe('current');
    expect(stateOf(destination({ delivery: { waitingSince: '2026-12-18T14:06:30Z' } }), NOW)).toBe('current');
    expect(stateOf(destination({ delivery: { deliveredAt: null } }), NOW)).toBe('new');
    expect(stateOf(destination({ delivery: { ...since, waitingEntries: 3 } }), NOW)).toBe('late');
    expect(stateOf(destination({ delivery: since }), NOW)).toBe('chain');
    expect(stateOf(destination({ enabled: false, delivery: TROUBLE.refused }), NOW)).toBe('paused');
  });

  it('does not name a time of loss when entries are kept for ever', () => {
    const kept = destination({ delivery: { ...TROUBLE.unreachable, keptUntil: null } });
    expect(usedUp(kept, NOW)).toBeUndefined();
    expect(leadOf([kept], NOW)).toEqual({ text: 'The destination is not up to date.' });
    const past = destination({ delivery: { ...TROUBLE.unreachable, keptUntil: '2026-12-18T14:00:00Z' } });
    expect(leadOf([past], NOW).more).toBe('Records are being lost now.');
  });

  it('blames an entry only when the receiver did', () => {
    const said = (kind: Destination, lastError: string) => {
      const cause = causeOf(lastError)!;
      return `${causeText(cause)} ${adviceFor(kind, cause)}`;
    };
    const entry = 'An entry was refused with status';
    expect(said(elastic(), `REFUSED entry 7: ${entry} 400.`)).toMatch(/^An entry was refused.*The mapping/);
    expect(said(elastic(), `REFUSED at entry 7: ${entry} 400.`)).toMatch(/^The receiver answered 400.*valid name/);
    expect(said(elastic(), `REFUSED at entries 7 to 9: ${entry} 403.`)).toMatch(/^The receiver answered 403.*credent/);
    expect(said(elastic(), 'REFUSED at entry 7: The answer is not one of the bulk API.')).toMatch(/Check the address/);
    expect(said(destination(), 'REFUSED entry 7: The receiver answered 400.')).toMatch(/Look in the log/);
    expect(said(destination(), 'REFUSED at entry 7: The receiver answered 400.')).toMatch(/acknowledgment off/);
  });

  it('counts another port, any path and other certificates as another place', () => {
    const stored = webhook({ settings: { url: 'https://hooks.example.com', caPem: pem('MIIB\nAAAA') } });
    const values = valuesOf(stored);
    expect(movesAway(stored, values)).toBe(false);
    expect(movesAway(stored, { ...values, url: 'https://HOOKS.example.com:443' })).toBe(false);
    expect(movesAway(stored, { ...values, url: 'https://hooks.example.com/audit' })).toBe(true);
    expect(movesAway(stored, { ...values, url: 'https://hooks.example.com?a=b' })).toBe(true);
    expect(movesAway(stored, { ...values, url: 'https://hooks.example.com/' })).toBe(true);
    expect(movesAway({ ...stored, hasPath: false }, { ...values, url: 'https://hooks.example.com/' })).toBe(false);
    expect(movesAway(stored, { ...values, url: 'https://hooks.example.com:8443' })).toBe(true);
    expect(movesAway(stored, { ...values, caPem: pem('MIIC') })).toBe(true);
    expect(movesAway(stored, { ...values, caPem: `Our authority\n${pem('MIIBAAAA')}\n` })).toBe(false);
  });

  it.each([
    ['http://hooks.example.com', 'Enter an address that begins with https://'],
    ['https://a:b@hooks.example.com', 'Leave user name and password out of the address.'],
    ['https://hooks.example.com/#x', 'Leave out the part from # on.'],
    ['https://hooks.example.com/a?b=c', null],
  ])('checks the address %s', (url, problem) => {
    expect(problemOf('WEBHOOK', 'url', { ...valuesOf(), url })).toBe(problem);
  });
});
