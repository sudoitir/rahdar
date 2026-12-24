import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ledger } from '../../test/features.ts';
import { act, screen, waitFor, within } from '@testing-library/react';
import { Notifications, notifications } from '@mantine/notifications';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';

import { paged } from '../../kernel/api/paging.ts';
import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { KAFKA_KINDS, KAFKA_SYSTEM } from '../../test/wire.ts';

const mocks = vi.hoisted(() => ({ search: {} as Record<string, unknown>, navigate: vi.fn() }));

vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useParams: () => ({ clusterId: 'k1' }),
  useSearch: () => mocks.search,
  useNavigate: () => mocks.navigate,
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));

const { DeadLettersView } = await import('./DeadLettersView.tsx');

beforeEach(() => {
  mocks.search = {};
  mocks.navigate.mockReset();
});
afterEach(() => act(() => notifications.clean()));

const topic = (name: string) => ({
  nodeId: 'n1',
  nodeName: '1',
  id: `kafka.topic/${name}`,
  kind: 'kafka.topic',
  kindLabel: { singular: 'Topic', plural: 'Topics' },
  name,
  delivery: ['PUBLISH_SUBSCRIBE'],
  subscriptionCount: 0,
  messageCount: 0,
  allowedActions: ['message:produce'],
});

const destination = (name: string, over: Record<string, unknown> = {}) => ({
  id: `kafka.topic/${name}`,
  kind: 'kafka.topic',
  kindLabel: { singular: 'Topic', plural: 'Topics' },
  name,
  purpose: 'dead-letter',
  subscriptions: [],
  source: 'broker',
  origins: ['kafka.topic/orders'],
  depth: 12,
  redrivenThrough: [],
  mappingId: null,
  ...over,
});

const matched = (name: string, over: Record<string, unknown> = {}) =>
  destination(name, {
    source: 'convention',
    evidence: 'name',
    rule: '{origin}.dlq',
    origins: [],
    nameOrigin: null,
    ...over,
  });

const NAMING = { topicNamesListed: true, topicNamesFailure: null, enabledRules: 12, excluded: 0 };
const exclusion = {
  topic: 'kafka.topic/lonely_dlq',
  name: 'lonely_dlq',
  createdBy: 'op',
  createdAt: '2026-12-05T10:00:00Z',
};
const rule = (pattern: string, over: Record<string, unknown> = {}) => ({
  id: `builtin:${pattern}`,
  pattern,
  builtin: true,
  enabled: true,
  convention: 'Common',
  matches: 1,
  ...over,
});

interface World {
  destinations?: unknown[];
  naming?: Record<string, unknown> | null;
  settingsAvailable?: boolean;
  permissions?: string[];
  excluded?: unknown[];
}

/** A Kafka cluster `k1`, signed in with `permissions`, whose dead letters, rules and exclusions are `world`'s. */
function mockWorld({
  destinations = [],
  naming = NAMING,
  settingsAvailable = true,
  permissions = ['*'],
  excluded = [],
}: World = {}) {
  server.use(
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'op',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions }],
      }),
    ),
    http.get('*/api/v1/clusters/k1', () =>
      HttpResponse.json({
        id: 'k1',
        name: 'events',
        description: null,
        system: KAFKA_SYSTEM,
        kinds: KAFKA_KINDS,
        topology: { clusterId: 'k1', nodes: [] },
        features: ledger({}, {}, 'kafka'),
        health: { level: 'OK', reasons: [] },
      }),
    ),
    http.get('*/api/v1/clusters/k1/dead-letters', () =>
      HttpResponse.json({
        destinations,
        settingsAvailable,
        naming: naming && { ...naming, excluded: excluded.length || naming.excluded },
      }),
    ),
    http.get('*/api/v1/clusters/k1/dead-letters/rules', () =>
      HttpResponse.json(paged([rule('{origin}.dlq'), rule('{origin}-dlt', { convention: 'Spring Kafka' })])),
    ),
    http.get('*/api/v1/clusters/k1/dead-letters/exclusions', () => HttpResponse.json(paged(excluded))),
    http.get('*/api/v1/clusters/k1/dead-letters/mappings', () => HttpResponse.json(paged([]))),
    http.get('*/api/v1/clusters/k1/destinations', () =>
      HttpResponse.json(paged([topic('orders'), topic('payments'), topic('orders.dlt'), topic('audit')])),
    ),
  );
}

const render = () =>
  renderWithProviders(
    <>
      <Notifications />
      <DeadLettersView />
    </>,
  );

const form = () => screen.findByRole('form', { name: 'Add a dead-letter topic' });
const menuOf = async (user: ReturnType<typeof userEvent.setup>, name: string) =>
  user.click(await screen.findByRole('button', { name: new RegExp(`^Actions for dead-letter topic ${name}`) }));

describe('the dead-letter view of a Kafka cluster', () => {
  it('lists dead-letter topics with who named them, their origins, their depth and how far a re-drive went', async () => {
    mockWorld({
      destinations: [
        destination('orders.dlt', { redrivenThrough: [{ partition: 0, offset: 120 }] }),
        destination('payments.dlt', {
          source: 'operator',
          mappingId: 'm1',
          origins: ['kafka.topic/payments', 'kafka.topic/refunds'],
          depth: null,
        }),
      ],
    });
    render();

    expect(await screen.findByRole('heading', { level: 1, name: 'Dead letters' })).toBeInTheDocument();
    const grid = await screen.findByRole('grid', { name: 'Dead-letter topics' });
    expect(await within(grid).findByText('orders.dlt')).toBeInTheDocument();
    expect(within(grid).getByText('Declared by the broker')).toBeInTheDocument();
    expect(within(grid).getByText('Mapped by an operator')).toBeInTheDocument();
    expect(within(grid).getByText('payments, refunds')).toBeInTheDocument();
    expect(within(grid).getByText('12')).toBeInTheDocument();
    // An unknown depth is said to be unknown, never 0.
    expect(within(grid).getByText('Not known')).toBeInTheDocument();
    expect(within(grid).getByText('partition 0 to offset 120')).toBeInTheDocument();
    expect(within(grid).getByText('Not re-driven yet')).toBeInTheDocument();
  });

  it('tells a name match from one the headers confirmed, and says Unknown when the name gives no origin', async () => {
    mockWorld({
      destinations: [
        matched('lonely.dlq'),
        matched('payments.dlq', { evidence: 'headers', origins: ['kafka.topic/payments'] }),
        matched('orders.dlq', { nameOrigin: 'kafka.topic/orders' }),
      ],
    });
    render();

    const grid = await screen.findByRole('grid', { name: 'Dead-letter topics' });
    expect(await within(grid).findByText('Confirmed by headers')).toBeInTheDocument();
    expect(within(grid).getAllByText('Matched by name')).toHaveLength(2);
    expect(within(grid).getByText('Unknown')).toBeInTheDocument();
    expect(within(grid).getByText("orders (from the topic's name)")).toBeInTheDocument();
  });

  it('offers Re-drive and Copy on each topic', async () => {
    mockWorld({ destinations: [destination('orders.dlt')] });
    render();

    expect(await screen.findByRole('button', { name: 'Re-drive orders.dlt' })).toBeEnabled();
    expect(screen.getByRole('button', { name: 'Copy orders.dlt to a topic' })).toBeEnabled();
  });
});

describe('the Named by filter', () => {
  const world = () =>
    mockWorld({
      destinations: [destination('orders.dlt'), matched('orders.dlq', { nameOrigin: 'kafka.topic/orders' })],
    });

  it('shows only the rows a naming rule matched for ?source=rule', async () => {
    mocks.search = { source: 'rule' };
    world();
    render();

    const grid = await screen.findByRole('grid', { name: 'Dead-letter topics' });
    expect(await within(grid).findByText('orders.dlq')).toBeInTheDocument();
    expect(within(grid).queryByText('orders.dlt')).toBeNull();
    expect(screen.getByRole('radio', { name: 'Naming rule' })).toBeChecked();
  });

  it('puts the choice in the address, keeping the rest of the search', async () => {
    mocks.search = { other: 1 };
    world();
    const user = userEvent.setup();
    render();

    await user.click(await screen.findByText('Broker'));

    expect(mocks.navigate).toHaveBeenCalledTimes(1);
    const options = mocks.navigate.mock.calls[0][0];
    expect(options.to).toBe('.');
    expect(options.search({ other: 1 })).toEqual({ other: 1, source: 'broker' });
  });

  it('says a filter left nothing, which is not an empty cluster, and clears it', async () => {
    mocks.search = { source: 'operator' };
    world();
    const user = userEvent.setup();
    render();

    expect(await screen.findByText('No dead-letter topic is named this way')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Clear filters' }));
    const options = mocks.navigate.mock.calls[0][0];
    expect(options.search({ source: 'operator' })).toEqual({ source: undefined });
  });
});

describe('what the grid says when it has no rows', () => {
  it('teaches how a topic is listed, naming the enabled rules, and focuses the rules heading', async () => {
    mockWorld({ naming: { ...NAMING, enabledRules: 11 } });
    const user = userEvent.setup();
    render();

    expect(await screen.findByText('No dead-letter topic found')).toBeInTheDocument();
    expect(screen.getByText(/one of the 11 enabled naming rules matches, or you add them/)).toBeInTheDocument();
    const toggle = within(screen.getByRole('heading', { level: 2, name: 'Naming rules' })).getByRole('button');
    expect(toggle).toHaveAttribute('aria-expanded', 'false');
    await user.click(screen.getByRole('button', { name: 'Review naming rules' }));
    // The closed section opens, and its heading's control takes focus.
    expect(toggle).toHaveAttribute('aria-expanded', 'true');
    expect(toggle).toHaveFocus();
  });

  it('focuses the form from Add a dead-letter topic', async () => {
    mockWorld();
    const user = userEvent.setup();
    render();

    // The empty state's action, not the section's heading, which has the same name and opens the same form.
    const empty = (await screen.findByText('No dead-letter topic found')).closest('section, div') as HTMLElement;
    await user.click((await screen.findAllByRole('button', { name: 'Add a dead-letter topic' }))[0]);
    expect(empty).toBeTruthy();
    const f = await form();
    await waitFor(() => expect(within(f).getByLabelText(/Dead-letter topic/)).toHaveFocus());
  });

  it('says it has not read the cluster, and shows no teaching, when nothing was ever read', async () => {
    mockWorld({ settingsAvailable: false });
    render();

    expect(await screen.findByText('Unavailable')).toBeInTheDocument();
    expect(screen.getByText(/dead-letter topics and topic list have not been read yet/)).toBeInTheDocument();
    expect(screen.queryByText('No dead-letter topic found')).toBeNull();
  });

  it('says the topic names were not listed, with the reason, beside the rows other sources gave', async () => {
    mockWorld({
      destinations: [destination('payments.dlt', { source: 'operator', mappingId: 'm1' })],
      naming: { ...NAMING, topicNamesListed: false, topicNamesFailure: 'the broker did not answer' },
    });
    render();

    expect(await screen.findByText('Not checked yet')).toBeInTheDocument();
    expect(screen.getByText(/because: the broker did not answer/)).toBeInTheDocument();
    expect(
      within(await screen.findByRole('grid', { name: 'Dead-letter topics' })).getByText('payments.dlt'),
    ).toBeInTheDocument();
  });
});

describe('excluding a topic', () => {
  const lonely = matched('lonely_dlq');

  it('asks first, with the focus on Cancel, and Escape leaves everything as it was and returns focus', async () => {
    mockWorld({ destinations: [lonely] });
    const puts: unknown[] = [];
    server.use(
      http.put('*/api/v1/clusters/k1/dead-letters/exclusions', async ({ request }) => {
        puts.push(await request.json());
        return HttpResponse.json(exclusion);
      }),
    );
    const user = userEvent.setup();
    render();

    await menuOf(user, 'lonely_dlq');
    await user.click(await screen.findByRole('menuitem', { name: /^Exclude from dead letters/ }));
    const dialog = await screen.findByRole('dialog', { name: 'Exclude lonely_dlq from dead letters?' });
    expect(within(dialog).getByText(/The topic and its records are not touched/)).toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: 'Cancel' })).toHaveFocus();

    await user.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    expect(puts).toEqual([]);
    expect(screen.getByRole('button', { name: /^Actions for dead-letter topic lonely_dlq/ })).toHaveFocus();
  });

  it('excludes the topic, announces it, and moves focus to the Excluded topics disclosure', async () => {
    const puts: unknown[] = [];
    let done = false;
    mockWorld({ destinations: [lonely] });
    server.use(
      http.get('*/api/v1/clusters/k1/dead-letters', () =>
        HttpResponse.json({
          destinations: done ? [] : [lonely],
          settingsAvailable: true,
          naming: { ...NAMING, excluded: done ? 1 : 0 },
        }),
      ),
      http.put('*/api/v1/clusters/k1/dead-letters/exclusions', async ({ request }) => {
        puts.push(await request.json());
        done = true;
        return HttpResponse.json(exclusion);
      }),
    );
    const user = userEvent.setup();
    render();

    await menuOf(user, 'lonely_dlq');
    await user.click(await screen.findByRole('menuitem', { name: /^Exclude from dead letters/ }));
    const dialog = await screen.findByRole('dialog', { name: 'Exclude lonely_dlq from dead letters?' });
    await user.click(within(dialog).getByRole('button', { name: 'Exclude topic' }));

    await waitFor(() => expect(puts).toEqual([{ topic: 'kafka.topic/lonely_dlq' }]));
    expect(await screen.findByText(/Excluded topic lonely_dlq/)).toBeInTheDocument();
    const disclosure = await screen.findByRole('button', { name: 'Excluded topics (1)' });
    await waitFor(() => expect(disclosure).toHaveFocus());
  });

  it('says why it failed and that the topic is still listed', async () => {
    mockWorld({ destinations: [lonely] });
    server.use(
      http.put('*/api/v1/clusters/k1/dead-letters/exclusions', () =>
        HttpResponse.json(
          {
            type: 'about:blank',
            title: 'Conflict',
            status: 409,
            detail: 'That topic is mapped by an operator.',
            code: 'dead-letter-topic-mapped',
          },
          { status: 409 },
        ),
      ),
    );
    const user = userEvent.setup();
    render();

    await menuOf(user, 'lonely_dlq');
    await user.click(await screen.findByRole('menuitem', { name: /^Exclude from dead letters/ }));
    await user.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Exclude topic' }));

    expect(await screen.findByText(/The topic is still listed; nothing changed\./)).toBeInTheDocument();
  });
});

describe('the Excluded topics disclosure', () => {
  it('is not there while nothing is excluded', async () => {
    mockWorld({ destinations: [destination('orders.dlt')] });
    render();

    await screen.findByText('orders.dlt');
    expect(screen.queryByRole('button', { name: /^Excluded topics/ })).toBeNull();
  });

  it('opens on its button, lists the topics, and includes one again at once', async () => {
    mockWorld({ excluded: [exclusion] });
    const deletes: string[] = [];
    server.use(
      http.delete('*/api/v1/clusters/k1/dead-letters/exclusions', ({ request }) => {
        deletes.push(new URL(request.url).searchParams.get('topic') ?? '');
        return new HttpResponse(null, { status: 204 });
      }),
    );
    const user = userEvent.setup();
    render();

    const toggle = await screen.findByRole('button', { name: 'Excluded topics (1)' });
    expect(toggle).toHaveAttribute('aria-expanded', 'false');
    await user.click(toggle);
    expect(toggle).toHaveAttribute('aria-expanded', 'true');
    const table = await screen.findByRole('table', { name: 'Excluded topics' });
    expect(await within(table).findByText('lonely_dlq')).toBeInTheDocument();

    await user.click(within(table).getByRole('button', { name: 'Include lonely_dlq again' }));
    await waitFor(() => expect(deletes).toEqual(['kafka.topic/lonely_dlq']));
    expect(await screen.findByText(/Included topic lonely_dlq/)).toBeInTheDocument();
  });

  it('says it could not read the list, and retries', async () => {
    mockWorld({ excluded: [exclusion] });
    let calls = 0;
    server.use(
      http.get('*/api/v1/clusters/k1/dead-letters/exclusions', () => {
        calls += 1;
        return calls === 1
          ? HttpResponse.json({ title: 'Server error', status: 500 }, { status: 500 })
          : HttpResponse.json(paged([exclusion]));
      }),
    );
    const user = userEvent.setup();
    render();

    await user.click(await screen.findByRole('button', { name: 'Excluded topics (1)' }));
    await user.click(await screen.findByRole('button', { name: 'Retry' }));
    expect(await screen.findByText('lonely_dlq')).toBeInTheDocument();
  });

  it('keeps Include again visible and disabled, with its reason, for a viewer', async () => {
    mockWorld({ excluded: [exclusion], permissions: ['message:read'] });
    const user = userEvent.setup();
    render();

    await user.click(await screen.findByRole('button', { name: 'Excluded topics (1)' }));
    const table = await screen.findByRole('table', { name: 'Excluded topics' });
    const include = await within(table).findByRole('button', { name: 'Include lonely_dlq again' });
    await waitFor(() => expect(include).toBeDisabled());
    // One notice for the page says why, instead of a "Why?" beside each control.
    expect(include).toHaveAccessibleDescription(/ask an administrator for Manage dead letters on this cluster/);
  });
});

describe('a topic mapped as an operator', () => {
  const mapped = destination('payments.dlt', {
    source: 'operator',
    mappingId: 'm1',
    origins: ['kafka.topic/payments'],
  });

  it('is removed after confirming, and the dialog says it may stay listed', async () => {
    mockWorld({ destinations: [mapped] });
    const deletes: string[] = [];
    server.use(
      http.delete('*/api/v1/clusters/k1/dead-letters/mappings/:id', ({ params }) => {
        deletes.push(String(params.id));
        return new HttpResponse(null, { status: 204 });
      }),
    );
    const user = userEvent.setup();
    render();

    await menuOf(user, 'payments.dlt');
    await user.click(await screen.findByRole('menuitem', { name: /^Remove mapping/ }));
    const dialog = await screen.findByRole('dialog', { name: 'Remove this mapping?' });
    expect(
      within(dialog).getByText(/It stays listed only if the broker declares it or a naming rule matches it/),
    ).toBeInTheDocument();
    expect(deletes).toHaveLength(0);
    await user.click(within(dialog).getByRole('button', { name: 'Remove mapping' }));

    await waitFor(() => expect(deletes).toEqual(['m1']));
  });

  it('is edited by filling the form with its origins and focusing them', async () => {
    mockWorld({ destinations: [mapped] });
    const user = userEvent.setup();
    render();

    await menuOf(user, 'payments.dlt');
    await user.click(await screen.findByRole('menuitem', { name: /^Edit origins/ }));

    const f = await form();
    await waitFor(() => expect(within(f).getByLabelText(/Dead-letter topic/)).toHaveValue('payments.dlt'));
    expect(within(f).getByRole('button', { name: 'Save origins' })).toBeInTheDocument();
    await waitFor(() => expect(within(f).getByLabelText(/Origin topics/)).toHaveFocus());
  });
});

describe('Map as an operator', () => {
  it('fills the form with the topic and the origin its name gave, and focuses the origins', async () => {
    mockWorld({ destinations: [matched('orders.dlq', { nameOrigin: 'kafka.topic/orders' })] });
    const user = userEvent.setup();
    render();

    await menuOf(user, 'orders.dlq');
    await user.click(await screen.findByRole('menuitem', { name: /^Map as an operator/ }));

    const f = await form();
    await waitFor(() => expect(within(f).getByLabelText(/Dead-letter topic/)).toHaveValue('orders.dlq'));
    expect(within(f).getByText('orders')).toBeInTheDocument();
    await waitFor(() => expect(within(f).getByLabelText(/Origin topics/)).toHaveFocus());
  });
});

describe('without the permission to manage dead letters', () => {
  it('keeps the manage controls visible, disabled and explained', async () => {
    mockWorld({ destinations: [matched('orders.dlq')], permissions: ['message:read'] });
    const user = userEvent.setup();
    render();

    expect(await screen.findByText('View only')).toBeInTheDocument();
    await user.click(
      within(screen.getByRole('heading', { level: 2, name: 'Add a dead-letter topic' })).getByRole('button'),
    );
    const f = await form();
    // Offered while the grants load; disabled once they say no, and described by the page's one notice.
    await waitFor(() => expect(within(f).getByRole('button', { name: 'Add dead-letter topic' })).toBeDisabled());
    expect(within(f).getByRole('button', { name: 'Add dead-letter topic' })).toHaveAccessibleDescription(
      /ask an administrator for Manage dead letters on this cluster/,
    );
    expect(screen.queryByRole('button', { name: /^Why .* is unavailable$/ })).toBeNull();

    await menuOf(user, 'orders.dlq');
    expect(await screen.findByRole('menuitem', { name: /^Exclude from dead letters/ })).toHaveAttribute(
      'aria-disabled',
      'true',
    );
    expect(screen.getByRole('menuitem', { name: /^Map as an operator/ })).toHaveAttribute('aria-disabled', 'true');
  });

  it('does not say that no dead-letter topic exists when the account may not see every topic', async () => {
    mockWorld();
    const gap = {
      certain: false,
      reason: 'Shows only the topics this account may see',
      grant: 'Describe on every topic',
    };
    server.use(
      http.get('*/api/v1/clusters/k1/dead-letters', () =>
        HttpResponse.json({ destinations: [], settingsAvailable: true, naming: NAMING, gaps: [gap] }),
      ),
    );
    render();
    expect(await screen.findByText('No dead-letter topics this account may see')).toBeInTheDocument();
    expect(screen.getByText(gap.reason)).toBeInTheDocument();
    expect(screen.queryByText('No dead-letter topic found')).not.toBeInTheDocument();
  });
});
