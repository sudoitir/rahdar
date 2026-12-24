import { beforeEach, describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { paged } from '../../kernel/api/paging.ts';
import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import type { RequestView } from './api.ts';
import { ASKED, CLUSTER } from './fixtures.ts';

let search: Record<string, unknown> = {};
const navigate = vi.fn();
vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useSearch: () => search,
  useNavigate: () => navigate,
  Link: ({ children, to, search: s }: { children: React.ReactNode; to?: string; search?: unknown }) => (
    <a href={`${to}${typeof s === 'object' ? `?${new URLSearchParams(s as Record<string, string>)}` : ''}`}>
      {children}
    </a>
  ),
}));

const { RequestsPage } = await import('./RequestsPage.tsx');

let sent: { path: string; body: unknown }[] = [];

function mockApi(one: RequestView = ASKED) {
  const record = async ({ request }: { request: Request }) => {
    const text = await request.text();
    sent.push({ path: new URL(request.url).pathname, body: text ? JSON.parse(text) : null });
    return HttpResponse.json(one);
  };
  server.use(
    http.get('*/api/v1/clusters', () => HttpResponse.json(paged([CLUSTER]))),
    http.get('*/api/v1/clusters/:id/creation-rules', () =>
      HttpResponse.json({
        namePatterns: [],
        lowerCase: true,
        maxPartitions: null,
        minReplicationFactor: null,
        maxRetention: null,
      }),
    ),
    http.get('*/api/v1/requests', () => HttpResponse.json(paged([one]))),
    http.get('*/api/v1/requests/:id', () => HttpResponse.json(one)),
    http.post('*/api/v1/requests', record),
    http.post('*/api/v1/requests/:id/:what', record),
  );
}

beforeEach(() => {
  search = {};
  sent = [];
  navigate.mockReset();
});

const pane = () => screen.findByRole('region', { name: 'The open request' });

describe('Requests', () => {
  it('lists who asked for what, and why', async () => {
    mockApi();
    renderWithProviders(<RequestsPage />);

    const grid = await screen.findByRole('grid', { name: 'Requests' });
    expect(await within(grid).findByText('orders.refunds')).toBeInTheDocument();
    expect(within(grid).getByText('Dana Whitfield')).toBeInTheDocument();
    expect(within(grid).getByText('Waiting')).toBeInTheDocument();
  });

  it('takes who may create it to the form with the name filled in', async () => {
    search = { open: 7 };
    mockApi();
    renderWithProviders(<RequestsPage />);

    expect(await within(await pane()).findByRole('link', { name: 'Create it' })).toHaveAttribute(
      'href',
      '/clusters/c1/destinations?create=orders.refunds&createKind=kafka.topic',
    );
    await userEvent.click(screen.getByRole('button', { name: 'Mark as created' }));
    await waitFor(() => expect(sent).toEqual([{ path: '/api/v1/requests/7/answer', body: { done: true } }]));
  });

  it('declines only with a reason', async () => {
    search = { open: 7 };
    mockApi();
    renderWithProviders(<RequestsPage />);

    await userEvent.click(await within(await pane()).findByRole('button', { name: 'Decline' }));
    const dialog = await screen.findByRole('dialog', { name: 'Decline orders.refunds' });
    await userEvent.click(within(dialog).getByRole('button', { name: 'Decline' }));
    expect(await within(dialog).findByText('Say why, or what to use instead.')).toBeInTheDocument();
    expect(sent).toEqual([]);

    await userEvent.type(within(dialog).getByRole('textbox'), 'Use orders.events.');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Decline' }));
    await waitFor(() => expect(sent[0]?.body).toEqual({ done: false, note: 'Use orders.events.' }));
  });

  it('offers the asker only to withdraw', async () => {
    search = { open: 7 };
    mockApi({ ...ASKED, mine: true, mayAnswer: false });
    renderWithProviders(<RequestsPage />);

    expect(await within(await pane()).findByRole('button', { name: 'Withdraw' })).toBeEnabled();
    expect(screen.queryByRole('link', { name: 'Create it' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Decline' })).not.toBeInTheDocument();
  });

  it('checks the name against the rules before it is sent', async () => {
    search = { ask: 'c1', kind: 'kafka.topic' };
    mockApi();
    renderWithProviders(<RequestsPage />);

    const dialog = await screen.findByRole('dialog', { name: 'New request' });
    await within(dialog).findByText(/lower case/i);
    await userEvent.type(within(dialog).getByRole('textbox', { name: 'Name' }), 'Orders');
    await userEvent.type(within(dialog).getByRole('textbox', { name: 'What it is for' }), 'Refund events.');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Send request' }));
    expect(sent).toEqual([]);

    await userEvent.clear(within(dialog).getByRole('textbox', { name: 'Name' }));
    await userEvent.type(within(dialog).getByRole('textbox', { name: 'Name' }), 'orders.refunds');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Send request' }));
    await waitFor(() =>
      expect(sent[0]?.body).toEqual({
        clusterId: 'c1',
        kind: 'kafka.topic',
        name: 'orders.refunds',
        reason: 'Refund events.',
      }),
    );
  });
});
