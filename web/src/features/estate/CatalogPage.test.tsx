import { beforeEach, describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { paged, type ListGap } from '../../kernel/api/paging.ts';
import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { catalogPage, ORDERS, UNDESCRIBED } from './catalogFixtures.ts';

let search: Record<string, unknown> = {};
const navigate = vi.fn();
vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useSearch: () => search,
  useNavigate: () => navigate,
  Link: ({ children, to, 'aria-label': label }: { children: React.ReactNode; to?: string; 'aria-label'?: string }) => (
    <a href={to ?? ''} aria-label={label}>
      {children}
    </a>
  ),
}));

const { CatalogPage } = await import('./CatalogPage.tsx');

let asked: URLSearchParams[] = [];
let actions: string[] = [];

function mockApi(gaps?: ListGap[], rows = [ORDERS, UNDESCRIBED]) {
  server.use(
    http.get('*/api/v1/clusters', () =>
      HttpResponse.json(
        paged([{ id: 'c1', name: 'us-east-kafka', health: 'OK', kinds: [], system: { id: 'kafka', name: 'Kafka' } }]),
      ),
    ),
    http.get('*/api/v1/estate/catalog', ({ request }) => {
      asked.push(new URL(request.url).searchParams);
      return HttpResponse.json(catalogPage(rows, gaps));
    }),
    http.get('*/api/v1/me/access', () =>
      HttpResponse.json({
        permissions: [],
        anywhere: [],
        teams: [],
        createPatterns: { subscription: [], destination: [] },
      }),
    ),
    http.get('*/api/v1/clusters/:id/access', () => HttpResponse.json({ actions })),
    http.get('*/api/v1/me/access/resource', () => HttpResponse.json({ actions })),
  );
}

beforeEach(() => {
  search = {};
  asked = [];
  actions = ['destination:update', 'subscription:update'];
  navigate.mockReset();
});

const open = (i: typeof ORDERS) => {
  search = { open: `${i.cluster.id}:${i.id}` };
};

describe('the Catalog', () => {
  it('lists what each resource is for and who owns it', async () => {
    mockApi();
    renderWithProviders(<CatalogPage />);

    const grid = await screen.findByRole('grid', { name: 'Catalog' });
    expect(await within(grid).findByText('orders.created')).toBeInTheDocument();
    expect(within(grid).getByText('Every order, once, when it is placed.')).toBeInTheDocument();
    expect(within(grid).getByText('Checkout')).toBeInTheDocument();
  });

  it('asks the server for what the address narrows it to', async () => {
    search = { q: 'order', tag: 'pii', owner: 'none', type: 'DESTINATION', cluster: 'c1', page: 2 };
    mockApi();
    renderWithProviders(<CatalogPage />);

    await waitFor(() => expect(asked).not.toHaveLength(0));
    expect(Object.fromEntries(asked[0]!)).toMatchObject({
      q: 'order',
      tag: 'pii',
      unowned: 'true',
      type: 'DESTINATION',
      cluster: 'c1',
      page: '2',
    });
    expect(asked[0]!.has('team')).toBe(false);
  });

  it('says why it may be short instead of saying that nothing is there', async () => {
    mockApi([{ certain: true, reason: 'us-east-kafka: b-2 did not answer. Its names are missing.' }], []);
    renderWithProviders(<CatalogPage />);

    expect(await screen.findByText(/b-2 did not answer/)).toBeInTheDocument();
    expect(screen.queryByText('Nothing here yet')).not.toBeInTheDocument();
  });

  it('sends what was seen with a change, so nobody is overwritten unseen', async () => {
    open(ORDERS);
    mockApi();
    let sent: unknown;
    server.use(
      http.put('*/api/v1/clusters/c1/resources/kafka.topic/orders.created/description', async ({ request }) => {
        sent = await request.json();
        return HttpResponse.json(
          { type: 'https://x/problems/stale-preview', title: 'Stale', detail: 'Changed.', status: 412 },
          { status: 412 },
        );
      }),
    );
    renderWithProviders(<CatalogPage />);

    await userEvent.click(await screen.findByRole('button', { name: 'Edit' }));
    const dialog = await screen.findByRole('dialog', { name: 'Describe orders.created' });
    const about = within(dialog).getByRole('textbox', { name: 'What it is for' });
    await userEvent.clear(about);
    await userEvent.type(about, 'Mine');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save' }));

    expect(await within(dialog).findByText('Someone else changed this')).toBeInTheDocument();
    expect(about).toHaveValue('Mine');
    expect(sent).toMatchObject({ text: 'Mine', tags: ['pii', 'tier-1'], seenAt: ORDERS.description.at });
  });

  it('starts from what was saved when it is opened again', async () => {
    open(ORDERS);
    mockApi();
    const at = '2026-12-24T08:00:00Z';
    const sent: { seenAt: string }[] = [];
    server.use(
      http.put('*/api/v1/clusters/c1/resources/kafka.topic/orders.created/description', async ({ request }) => {
        sent.push((await request.json()) as { seenAt: string });
        return HttpResponse.json({ ...ORDERS.description, text: 'Mine', at });
      }),
    );
    renderWithProviders(<CatalogPage />);
    await userEvent.click(await screen.findByRole('button', { name: 'Edit' }));
    // The list is slow to answer again.
    server.use(http.get('*/api/v1/estate/catalog', () => new Promise<never>(() => {})));
    await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());

    await userEvent.click(screen.getByRole('button', { name: 'Edit' }));
    const again = await screen.findByRole('dialog');
    expect(within(again).getByRole('textbox', { name: 'What it is for' })).toHaveValue('Mine');
    await userEvent.click(within(again).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(sent.map((s) => s.seenAt)).toEqual([ORDERS.description.at, at]));
  });

  it('tells two groups of one name apart by what they read', async () => {
    const reads = (topic: string) => ({
      ...UNDESCRIBED,
      id: `kafka.group-topic/billing/${topic}`,
      name: 'billing',
      kindLabel: 'group',
      destination: topic,
    });
    const refunds = reads('refunds');
    open(refunds);
    mockApi(undefined, [reads('orders'), refunds]);
    renderWithProviders(<CatalogPage />);

    await userEvent.click(await screen.findByRole('button', { name: 'Describe' }));
    expect(await screen.findByRole('dialog', { name: 'Describe billing on refunds' })).toBeInTheDocument();
  });

  it('does not let a group be described when what it reads is hidden', async () => {
    const hidden = { ...UNDESCRIBED, id: 'kafka.group-topic/billing/salaries', name: 'billing', destination: null };
    open(hidden);
    mockApi(undefined, [hidden]);
    renderWithProviders(<CatalogPage />);

    expect(await screen.findByRole('button', { name: 'Describe' })).toBeDisabled();
    expect(within(screen.getByRole('grid')).getByText('No access')).toBeInTheDocument();
  });

  it('keeps the chosen owner in its filter when that team owns nothing here', async () => {
    search = { owner: 'gone' };
    mockApi(undefined, []);
    renderWithProviders(<CatalogPage />);

    expect(await screen.findByDisplayValue('A team that owns nothing here')).toBeInTheDocument();
  });

  it('refuses a link that is no web address before anything is sent', async () => {
    open(UNDESCRIBED);
    mockApi();
    renderWithProviders(<CatalogPage />);

    await userEvent.click(await screen.findByRole('button', { name: 'Describe' }));
    const dialog = await screen.findByRole('dialog');
    await userEvent.type(within(dialog).getByRole('textbox', { name: 'Link' }), 'javascript:alert(1)');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save' }));

    expect(await within(dialog).findByText(/starts with https/)).toBeInTheDocument();
  });

  it('keeps the button, disabled and explained, for someone who may not change the resource', async () => {
    actions = [];
    open(ORDERS);
    mockApi();
    renderWithProviders(<CatalogPage />);

    await waitFor(async () => expect(await screen.findByRole('button', { name: 'Edit' })).toBeDisabled());
    await userEvent.click(screen.getByRole('button', { name: 'Why describing orders.created is unavailable' }));
    expect(await screen.findByText(/destination:update/)).toBeInTheDocument();
  });
});
