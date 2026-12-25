import { beforeEach, describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { paged } from '../../../kernel/api/paging.ts';
import { holdByKeyboard } from '../../../test/hold.ts';
import { NOTES_ID, NOTES_KIND, notesDetail } from '../../../test/pluginClusters.ts';
import { renderAppAt } from '../../../test/render.tsx';
import { server } from '../../../test/setup.ts';

type Detail = ReturnType<typeof notesDetail>;

const API = '*/api/v1/plugin-clusters';
const brokerReads: string[] = [];

/** The server with one cluster of a plugin's kind, as `detail` says it is. */
function serve(detail: Detail | null, permissions: string[] = ['*']) {
  server.use(
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'operator',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions }],
      }),
    ),
    http.get('*/api/v1/clusters', () => HttpResponse.json(paged([]))),
    http.get('*/api/v1/clusters/:id', ({ params }) => {
      brokerReads.push(String(params.id));
      return HttpResponse.json({ type: 'x/not-a-broker-cluster', title: 'Not a broker' }, { status: 409 });
    }),
    http.get('*/api/v1/environments', () => HttpResponse.json(paged([]))),
    http.get('*/api/v1/alerts/firing/counts', () => HttpResponse.json(paged([]))),
    http.get(`${API}/kinds`, () => HttpResponse.json(paged([NOTES_KIND]))),
    http.get(API, () => HttpResponse.json(paged(detail ? [detail.summary] : []))),
    http.get(`${API}/:id`, () => HttpResponse.json(detail ?? {}, { status: detail ? 200 : 404 })),
  );
}

describe('a cluster whose kind a plugin adds', () => {
  beforeEach(() => {
    window.localStorage.clear();
    brokerReads.length = 0;
  });

  it('is in the list of clusters with its kind and its health', async () => {
    serve(notesDetail({}, { health: 'UNREACHABLE' }));
    renderAppAt('/clusters');
    const row = await screen.findByRole('row', { name: /invoices-notes/ });
    expect(row).toHaveTextContent('Notes service');
    expect(row).toHaveTextContent('Not answering');
  });

  it('opens on an overview that says what is wrong and what the service reports', async () => {
    serve(notesDetail({}, { health: 'CRITICAL', cause: 'The archive is full.' }));
    renderAppAt(`/clusters/${NOTES_ID}`);
    expect(await screen.findByText('The archive is full.')).toBeInTheDocument();
    expect(screen.getByText('42 ms')).toBeInTheDocument();
    expect(screen.getByText('1,204')).toBeInTheDocument();
    const views = screen.getByRole('navigation', { name: 'Cluster views' });
    expect(
      within(views)
        .getAllByRole('link')
        .map((link) => link.textContent),
    ).toEqual(['Overview', 'Settings']);
    expect(brokerReads).toEqual([]);
  });

  it('shows markup in what a service says as text', async () => {
    const bad = '<img src=x onerror=alert(1)>';
    serve(notesDetail({ facts: [{ label: bad, value: bad }] }, { health: 'DEGRADED', cause: bad, version: bad }));
    const { container } = renderAppAt(`/clusters/${NOTES_ID}`);
    expect((await screen.findAllByText(bad)).length).toBeGreaterThanOrEqual(4);
    expect(container.querySelector('img[src="x"]')).toBeNull();
  });

  it('says that a page of the brokers is not for it, and mounts none', async () => {
    serve(notesDetail());
    renderAppAt(`/clusters/${NOTES_ID}/subscriptions`);
    expect(await screen.findByText('This page is for message brokers')).toBeInTheDocument();
  });

  it('says why nobody looks after it when its plugin is off, and offers no change', async () => {
    serve(notesDetail({}, { pluginState: 'DISABLED' }));
    renderAppAt(`/clusters/${NOTES_ID}/settings`);
    expect(await screen.findByText(/Its plugin is turned off/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open Plugins' })).toBeInTheDocument();
    expect(screen.getByText('https://notes.example.com')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Save connection' })).not.toBeInTheDocument();
  });

  it('is registered with the fields its plugin declares, once the check passed', async () => {
    const user = userEvent.setup();
    const sent: Record<string, unknown>[] = [];
    serve(null);
    server.use(
      http.post(API, async ({ request }) => {
        const body = (await request.json()) as Record<string, unknown>;
        sent.push(body);
        if (new URL(request.url).searchParams.get('dryRun') === 'true') {
          return HttpResponse.json({ passed: true, health: 'OK', version: '4.2.0', facts: [] });
        }
        serve(notesDetail());
        return HttpResponse.json(notesDetail(), { status: 201 });
      }),
    );
    const { router } = renderAppAt('/clusters/new?system=acme-notes:service');

    await user.type(await screen.findByLabelText(/^Name/), 'invoices-notes');
    await user.type(screen.getByLabelText(/Base URL/), 'https://notes.example.com');
    expect(screen.getByRole('button', { name: 'Register cluster' })).toBeDisabled();
    await user.click(screen.getByRole('button', { name: 'Check connection' }));
    expect(await screen.findByText('The service answered')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Register cluster' }));

    await waitFor(() => expect(router.state.location.pathname).toBe(`/clusters/${NOTES_ID}`));
    expect(sent[1]).toMatchObject({
      kind: 'acme-notes:service',
      name: 'invoices-notes',
      authType: 'none',
      config: { address: 'https://notes.example.com', timeout: 'PT30S', archive: false },
    });
  });

  it('puts a refusal of the server on the field it is about', async () => {
    const user = userEvent.setup();
    serve(null);
    server.use(
      http.post(API, () =>
        HttpResponse.json(
          { type: 'x/endpoint-refused', title: 'Refused', detail: 'This address is not allowed.', field: 'address' },
          { status: 400 },
        ),
      ),
    );
    renderAppAt('/clusters/new?system=acme-notes:service');
    await user.type(await screen.findByLabelText(/^Name/), 'x');
    const address = screen.getByLabelText(/Base URL/);
    await user.type(address, 'http://169.254.169.254');
    await user.click(screen.getByRole('button', { name: 'Check connection' }));
    await waitFor(() => expect(address).toBeInvalid());
    expect(address).toHaveAccessibleDescription(expect.stringContaining('not allowed'));
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('renames without a check, and sends no connection', async () => {
    const user = userEvent.setup();
    const sent: unknown[] = [];
    serve(notesDetail());
    server.use(
      http.patch(`${API}/:id`, async ({ request }) => {
        sent.push(await request.json());
        return HttpResponse.json(notesDetail({ revision: 4 }, { name: 'billing-notes' }));
      }),
    );
    renderAppAt(`/clusters/${NOTES_ID}/settings`);
    const name = await screen.findByLabelText(/^Name/);
    await user.clear(name);
    await user.type(name, 'billing-notes');
    await user.click(screen.getByRole('button', { name: 'Save connection' }));
    await waitFor(() => expect(sent).toEqual([{ revision: 3, name: 'billing-notes', description: '' }]));
  });

  it('is removed by holding the button, after saying what goes with it', async () => {
    const user = userEvent.setup();
    let removed = 0;
    serve(notesDetail());
    server.use(
      http.delete(`${API}/:id`, ({ request }) => {
        if (new URL(request.url).searchParams.get('dryRun') === 'true') {
          return HttpResponse.json({ roleGrants: 2, tokenGrants: 1, alertRules: 0 });
        }
        removed += 1;
        serve(null);
        return new HttpResponse(null, { status: 204 });
      }),
    );
    const { router } = renderAppAt(`/clusters/${NOTES_ID}/settings?tab=remove`);
    await user.click(await screen.findByRole('button', { name: 'Remove cluster…' }));
    const dialog = await screen.findByRole('dialog');
    expect(await within(dialog).findByText(/2 role assignments and 1 API key permission/)).toBeInTheDocument();
    await holdByKeyboard(within(dialog).getByRole('button', { name: 'Remove cluster' }));
    await waitFor(() => expect(router.state.location.pathname).toBe('/clusters'));
    expect(removed).toBe(1);
  });

  it('is read-only without the permission, with the reason', async () => {
    serve(notesDetail(), ['cluster:read']);
    renderAppAt(`/clusters/${NOTES_ID}/settings`);
    expect(await screen.findByText(/You do not have the "Change the connection" permission/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Save connection' })).not.toBeInTheDocument();
  });
});

describe('the list of every cluster', () => {
  it('shows the rest and says so when the plugins’ list cannot be read', async () => {
    serve(null);
    server.use(
      http.get('*/api/v1/clusters', () =>
        HttpResponse.json(
          paged([
            {
              id: 'c1',
              name: 'eu-west-kafka',
              system: { id: 'kafka', name: 'Apache Kafka' },
              health: 'OK',
              reachability: 'ALL',
              nodeCount: 3,
              updatedAt: '2026-12-25T10:00:00Z',
              features: {},
            },
          ]),
        ),
      ),
      http.get(API, () => HttpResponse.json({ title: 'No' }, { status: 500 })),
    );
    renderAppAt('/clusters');
    expect(await screen.findByText('Some clusters are missing here')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'eu-west-kafka' })).toBeInTheDocument();
  });

  it('opens a broker’s cluster when the plugins’ list cannot be read', async () => {
    serve(null);
    server.use(
      http.get(API, () => HttpResponse.json({ title: 'Broken' }, { status: 500 })),
      http.get('*/api/v1/clusters/:id', ({ params }) => {
        brokerReads.push(String(params.id));
        return HttpResponse.json({ title: 'Broken' }, { status: 500 });
      }),
    );
    renderAppAt('/clusters/c1/settings');
    await waitFor(() => expect(brokerReads).toContain('c1'));
  });

  it('does not call an estate empty when a list could not be read', async () => {
    serve(null);
    server.use(http.get(API, () => HttpResponse.json({ title: 'No' }, { status: 500 })));
    renderAppAt('/clusters');
    expect(await screen.findByRole('alert')).toBeInTheDocument();
    expect(screen.queryByText('No clusters yet')).not.toBeInTheDocument();
  });
});
