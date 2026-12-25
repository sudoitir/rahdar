import { afterEach, describe, expect, it } from 'vitest';
import { act, screen, waitFor, within } from '@testing-library/react';
import { Notifications, notifications } from '@mantine/notifications';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';

import { paged } from '../../kernel/api/paging.ts';
import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { NamingRules } from './NamingRules.tsx';

afterEach(() => act(() => notifications.clean()));

const builtin = (pattern: string, over: Record<string, unknown> = {}) => ({
  id: `builtin:${pattern}`,
  pattern,
  builtin: true,
  enabled: true,
  convention: 'Common',
  matches: 2,
  ...over,
});

const custom = {
  id: 'r1',
  pattern: '{origin}.failed',
  builtin: false,
  enabled: true,
  matches: 1,
  createdBy: 'op',
  createdAt: '2026-12-05T10:00:00Z',
};

function mockWorld(
  permissions: string[] = ['*'],
  rules: unknown[] = [builtin('{origin}.dlq'), builtin('{origin}-dlt', { convention: 'Spring Kafka' }), custom],
) {
  server.use(
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'op',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions }],
      }),
    ),
    http.get('*/api/v1/clusters/k1/dead-letters/rules', () => HttpResponse.json(paged(rules))),
  );
}

const render = (listed = true) =>
  renderWithProviders(
    <>
      <Notifications />
      <NamingRules clusterId="k1" topicNamesListed={listed} />
    </>,
  );

const table = () => screen.findByRole('table', { name: 'Naming rules' });
const form = () => screen.findByRole('form', { name: 'Add a naming rule' });

describe('the naming rules table', () => {
  it('lists each rule with where it comes from, how many topics it matches, and whether it is built in', async () => {
    mockWorld();
    render();

    const rules = await table();
    expect(await within(rules).findByText('{origin}-dlt')).toBeInTheDocument();
    expect(within(rules).getByText('Spring Kafka')).toBeInTheDocument();
    expect(within(rules).getByText('Added by op')).toBeInTheDocument();
    expect(within(rules).getByText('1 topic')).toBeInTheDocument();
    expect(within(rules).getAllByText('2 topics')).toHaveLength(2);
    expect(within(rules).getAllByText('Built in')).toHaveLength(2);
    expect(within(rules).getByRole('switch', { name: 'Use rule {origin}-dlt' })).toBeChecked();
  });

  it('says Not known where the topic names were never listed', async () => {
    mockWorld(['*'], [builtin('{origin}.dlq', { matches: null })]);
    render();

    expect(await within(await table()).findByText('Not known')).toBeInTheDocument();
  });

  it('keeps a switch busy while its change is in flight, then shows the server state', async () => {
    mockWorld();
    let release: () => void = () => {};
    const gate = new Promise<void>((resolve) => (release = resolve));
    const bodies: unknown[] = [];
    server.use(
      http.put('*/api/v1/clusters/k1/dead-letters/rules/:id', async ({ request, params }) => {
        bodies.push([params.id, await request.json()]);
        await gate;
        server.use(
          http.get('*/api/v1/clusters/k1/dead-letters/rules', () =>
            HttpResponse.json(paged([builtin('{origin}.dlq', { enabled: false })])),
          ),
        );
        return HttpResponse.json(builtin('{origin}.dlq', { enabled: false }));
      }),
    );
    const user = userEvent.setup();
    render();

    const toggle = await within(await table()).findByRole('switch', { name: 'Use rule {origin}.dlq' });
    await user.click(toggle);
    // It lists topics, so switching it off says how many stop being listed first.
    const dialog = await screen.findByRole('dialog', { name: 'Switch off rule {origin}.dlq?' });
    expect(
      within(dialog).getByText(/The 2 topics it matches stop being listed as dead-letter topics, unless the broker/),
    ).toBeInTheDocument();
    expect(bodies).toEqual([]);
    await user.click(within(dialog).getByRole('button', { name: 'Switch off' }));

    await waitFor(() => expect(toggle).toBeDisabled());
    expect(toggle).toHaveAttribute('aria-busy', 'true');
    // The switch does not run ahead of the server.
    expect(toggle).toBeChecked();
    release();

    await waitFor(() => expect(toggle).not.toBeChecked());
    expect(toggle).toBeEnabled();
    expect(bodies).toEqual([['builtin:{origin}.dlq', { enabled: false }]]);
    expect(await screen.findByText(/Switched off rule \{origin\}\.dlq/)).toBeInTheDocument();
  });

  it('switches off a rule that matches nothing at once, and asks nothing', async () => {
    mockWorld();
    const bodies: unknown[] = [];
    server.use(
      http.get('*/api/v1/clusters/k1/dead-letters/rules', () =>
        HttpResponse.json(paged([builtin('{origin}.dlq', { matches: 0 })])),
      ),
      http.put('*/api/v1/clusters/k1/dead-letters/rules/:id', async ({ request, params }) => {
        bodies.push([params.id, await request.json()]);
        return HttpResponse.json(builtin('{origin}.dlq', { matches: 0, enabled: false }));
      }),
    );
    const user = userEvent.setup();
    render();

    await user.click(await within(await table()).findByRole('switch', { name: 'Use rule {origin}.dlq' }));

    await waitFor(() => expect(bodies).toEqual([['builtin:{origin}.dlq', { enabled: false }]]));
    expect(screen.queryByRole('dialog')).toBeNull();
  });

  it('says a switch failed, and leaves it as it was', async () => {
    mockWorld();
    server.use(
      http.put('*/api/v1/clusters/k1/dead-letters/rules/:id', () =>
        HttpResponse.json(
          { type: 'about:blank', title: 'Server error', status: 500, detail: 'It broke.' },
          { status: 500 },
        ),
      ),
    );
    const user = userEvent.setup();
    render();

    const toggle = await within(await table()).findByRole('switch', { name: 'Use rule {origin}.dlq' });
    await user.click(toggle);
    await user.click(
      within(await screen.findByRole('dialog', { name: 'Switch off rule {origin}.dlq?' })).getByRole('button', {
        name: 'Switch off',
      }),
    );

    expect(await screen.findByText(/The rule is as shown; try again\./)).toBeInTheDocument();
    expect(toggle).toBeChecked();
  });

  it('removes a rule of its own after saying what stops being listed', async () => {
    mockWorld();
    const deletes: string[] = [];
    server.use(
      http.delete('*/api/v1/clusters/k1/dead-letters/rules/:id', ({ params }) => {
        deletes.push(String(params.id));
        return new HttpResponse(null, { status: 204 });
      }),
    );
    const user = userEvent.setup();
    render();

    await user.click(await within(await table()).findByRole('button', { name: 'Remove rule {origin}.failed' }));
    const dialog = await screen.findByRole('dialog', { name: 'Remove rule {origin}.failed?' });
    expect(
      within(dialog).getByText(
        /The 1 topics it matches stop being listed, unless the broker, another rule or a mapping names them/,
      ),
    ).toBeInTheDocument();
    expect(deletes).toEqual([]);
    await user.click(within(dialog).getByRole('button', { name: 'Remove rule' }));

    await waitFor(() => expect(deletes).toEqual(['r1']));
    expect(await screen.findByText(/Removed rule \{origin\}\.failed/)).toBeInTheDocument();
  });

  it('keeps the controls visible, disabled and explained for a viewer', async () => {
    mockWorld(['message:read']);
    render();

    const rules = await table();
    await waitFor(() => expect(within(rules).getByRole('switch', { name: 'Use rule {origin}.dlq' })).toBeDisabled());
    expect(within(rules).getByRole('button', { name: 'Remove rule {origin}.failed' })).toBeDisabled();
    expect(within(await form()).getByRole('button', { name: 'Add rule' })).toBeDisabled();
    expect(within(await form()).getAllByRole('button', { name: /^Why .* is unavailable$/ }).length).toBeGreaterThan(0);
  });
});

describe('the add-a-rule form', () => {
  it('says on blur what the grammar refuses, with the server words, before anything is sent', async () => {
    mockWorld();
    const user = userEvent.setup();
    render();
    const f = await form();

    await user.type(within(f).getByLabelText('Pattern'), 'orders.failed');
    await user.tab();

    expect(await within(f).findByText("Use {origin} once, where the original topic's name goes.")).toBeInTheDocument();
  });

  it('previews the topics a pattern matches once typing stops', async () => {
    mockWorld();
    const patterns: string[] = [];
    server.use(
      http.get('*/api/v1/clusters/k1/dead-letters/rules/preview', ({ request }) => {
        patterns.push(new URL(request.url).searchParams.get('pattern') ?? '');
        return HttpResponse.json({
          total: 1,
          matches: [
            { topic: 'kafka.topic/orders.failed', name: 'orders.failed', origin: 'kafka.topic/orders', listedAs: null },
          ],
        });
      }),
    );
    const user = userEvent.setup();
    render();
    const f = await form();

    await user.type(within(f).getByLabelText('Pattern'), '{{origin}.failed');

    expect(await within(f).findByText('Matches 1 topic:')).toBeInTheDocument();
    expect(within(f).getByText('orders.failed for orders')).toBeInTheDocument();
    expect(patterns).toEqual(['{origin}.failed']);
  });

  it('marks a topic that is already listed or excluded, and says how many the list leaves out', async () => {
    mockWorld();
    server.use(
      http.get('*/api/v1/clusters/k1/dead-letters/rules/preview', () =>
        HttpResponse.json({
          total: 22,
          matches: [
            { topic: 'kafka.topic/a.failed', name: 'a.failed', origin: 'kafka.topic/a', listedAs: 'broker' },
            { topic: 'kafka.topic/b.failed', name: 'b.failed', origin: null, listedAs: 'excluded' },
          ],
        }),
      ),
    );
    const user = userEvent.setup();
    render();
    const f = await form();

    await user.type(within(f).getByLabelText('Pattern'), '{{origin}.failed');

    expect(await within(f).findByText('Matches 22 topics. The first 2, by name:')).toBeInTheDocument();
    // Every name the server sent, in a scrollable list a keyboard can reach.
    const list = within(f).getByRole('region', { name: 'Matching topics, scrollable' });
    expect(within(list).getByText('a.failed for a (already listed)')).toBeInTheDocument();
    expect(within(list).getByText('b.failed, origin unknown (excluded)')).toBeInTheDocument();
  });

  it('says when no topic matches yet', async () => {
    mockWorld();
    server.use(
      http.get('*/api/v1/clusters/k1/dead-letters/rules/preview', () => HttpResponse.json({ total: 0, matches: [] })),
    );
    const user = userEvent.setup();
    render();
    const f = await form();

    await user.type(within(f).getByLabelText('Pattern'), '{{origin}.failed');

    expect(await within(f).findByText('No topic on this cluster matches it yet.')).toBeInTheDocument();
  });

  it('says it cannot show matches before the topic names were listed, and asks nothing', async () => {
    mockWorld();
    let asked = 0;
    server.use(
      http.get('*/api/v1/clusters/k1/dead-letters/rules/preview', () => {
        asked += 1;
        return HttpResponse.json({ total: 0, matches: [] });
      }),
    );
    const user = userEvent.setup();
    render(false);
    const f = await form();

    await user.type(within(f).getByLabelText('Pattern'), '{{origin}.failed');

    expect(
      await within(f).findByText(/has not listed this cluster's topics yet, so it cannot show matches/),
    ).toBeInTheDocument();
    expect(asked).toBe(0);
  });

  it('shows no preview for a pattern the grammar refuses', async () => {
    mockWorld();
    const user = userEvent.setup();
    render();
    const f = await form();

    await user.type(within(f).getByLabelText('Pattern'), 'orders.failed');
    await new Promise((resolve) => setTimeout(resolve, 400));

    expect(within(f).queryByText('Topics this rule matches')).toBeNull();
  });

  it('adds the rule, clears the field and says it was added', async () => {
    mockWorld();
    const bodies: unknown[] = [];
    server.use(
      http.post('*/api/v1/clusters/k1/dead-letters/rules', async ({ request }) => {
        bodies.push(await request.json());
        return HttpResponse.json(custom, { status: 201 });
      }),
      http.get('*/api/v1/clusters/k1/dead-letters/rules/preview', () => HttpResponse.json({ total: 0, matches: [] })),
    );
    const user = userEvent.setup();
    render();
    const f = await form();

    await user.type(within(f).getByLabelText('Pattern'), '{{origin}.failed');
    await user.click(within(f).getByRole('button', { name: 'Add rule' }));

    await waitFor(() => expect(bodies).toEqual([{ pattern: '{origin}.failed' }]));
    expect(await screen.findByText(/Added rule \{origin\}\.failed/)).toBeInTheDocument();
    await waitFor(() => expect(within(f).getByLabelText('Pattern')).toHaveValue(''));
  });

  it("puts the server's pattern problem beside the field", async () => {
    mockWorld();
    server.use(
      http.get('*/api/v1/clusters/k1/dead-letters/rules/preview', () => HttpResponse.json({ total: 0, matches: [] })),
      http.post('*/api/v1/clusters/k1/dead-letters/rules', () =>
        HttpResponse.json(
          {
            type: 'https://rahdar.dev/problems/invalid-dead-letter-rule',
            title: 'That naming rule cannot be saved',
            status: 409,
            detail: 'That rule already exists.',
            code: 'invalid-dead-letter-rule',
            errors: [{ field: 'pattern', message: 'That rule already exists.' }],
          },
          { status: 409 },
        ),
      ),
    );
    const user = userEvent.setup();
    render();
    const f = await form();

    await user.type(within(f).getByLabelText('Pattern'), '{{origin}.dlq');
    await user.click(within(f).getByRole('button', { name: 'Add rule' }));

    expect(await within(f).findByText('That rule already exists.')).toBeInTheDocument();
  });

  it('says in the form when the server refuses with no field, and that nothing was added', async () => {
    mockWorld();
    server.use(
      http.get('*/api/v1/clusters/k1/dead-letters/rules/preview', () => HttpResponse.json({ total: 0, matches: [] })),
      http.post('*/api/v1/clusters/k1/dead-letters/rules', () =>
        HttpResponse.json(
          {
            type: 'about:blank',
            title: 'Conflict',
            status: 409,
            detail: 'A cluster keeps at most 50 rules of its own. Remove one first.',
          },
          { status: 409 },
        ),
      ),
    );
    const user = userEvent.setup();
    render();
    const f = await form();

    await user.type(within(f).getByLabelText('Pattern'), '{{origin}.dlq');
    await user.click(within(f).getByRole('button', { name: 'Add rule' }));

    expect(await within(f).findByText(/Nothing was added\./)).toBeInTheDocument();
  });

  it('says a new rule waits for approval, and clears the form instead of showing an error', async () => {
    mockWorld();
    server.use(
      http.get('*/api/v1/clusters/k1/dead-letters/rules/preview', () => HttpResponse.json({ total: 0, matches: [] })),
      http.post('*/api/v1/clusters/k1/dead-letters/rules', () =>
        HttpResponse.json(
          { heldOperation: { id: 'h-1', summary: 'Add the naming rule' } },
          { status: 202, headers: { 'X-Rahdar-Held-Operation': 'h-1' } },
        ),
      ),
    );
    const user = userEvent.setup();
    render();
    const f = await form();

    await user.type(within(f).getByLabelText('Pattern'), '{{origin}.lost');
    await user.click(within(f).getByRole('button', { name: 'Add rule' }));

    expect(await screen.findByText(/Add the naming rule waits for a second person/)).toBeInTheDocument();
    expect(within(f).getByLabelText('Pattern')).toHaveValue('');
    expect(within(f).queryByText(/Nothing was added/)).not.toBeInTheDocument();
  });
});
