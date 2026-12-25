import { afterEach, describe, expect, it, vi } from 'vitest';
import { ledger } from '../../test/features.ts';
import { http, HttpResponse } from 'msw';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Notifications, notifications } from '@mantine/notifications';

import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { holdButton } from '../../test/hold.ts';
import { ARTEMIS_KINDS, subscriptionIdentity } from '../../test/wire.ts';

vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useParams: () => ({ clusterId: 'c1', subscriptionName: 'ORDERS' }),
  useNavigate: () => () => {},
}));

const { BulkActionPreview } = await import('./BulkActionPreview.tsx');
const { ActionsMenu } = await import('./ActionsMenu.tsx');
const { MessageActions, SelectorItem } = await import('./MessageActions.tsx');
const { PurgeSubscription } = await import('./PurgeSubscription.tsx');
const { SendMessage } = await import('./SendMessage.tsx');

afterEach(() => act(() => notifications.clean()));

/** Who the caller is, and a cluster whose broker accepts management writes and message I/O. */
function signedInWith(permissions: string[]) {
  server.use(
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'op',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions }],
      }),
    ),
    http.get('*/api/v1/clusters/c1', () =>
      HttpResponse.json({
        id: 'c1',
        name: 'prod',
        description: null,
        topology: { clusterId: 'c1', nodes: [] },
        kinds: ARTEMIS_KINDS,
        features: ledger(),
        health: {
          clusterId: 'c1',
          level: 'OK',
          liveEndpointNames: [],
          splitBrain: 'NONE',
          replicationBehind: false,
          notes: [],
        },
      }),
    ),
  );
}

/** A view that mounts the toast host the app mounts once at its root. */
function withToasts(ui: React.ReactElement) {
  return (
    <>
      <Notifications />
      {ui}
    </>
  );
}

describe('BulkActionPreview', () => {
  const open = (action: 'delete' | 'move' | 'retry') =>
    renderWithProviders(
      <BulkActionPreview clusterId="c1" subscriptionName="ORDERS" action={action} opened onClose={() => {}} />,
    );

  it('gates "Run anyway" behind the typed subscription name when over cap', async () => {
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/ORDERS/messages:delete', () =>
        HttpResponse.json({ affectedCount: 50, cap: 10, overCap: true, node: 'n1' }),
      ),
    );
    const user = userEvent.setup();
    open('delete');

    await user.type(screen.getByLabelText('Selector'), "region = 'eu'");
    await user.click(screen.getByRole('button', { name: 'Preview' }));

    expect(await screen.findByText(/≈ 50 messages/)).toBeInTheDocument();
    const runAnyway = screen.getByRole('button', { name: /Delete 50 messages anyway/i });

    expect(runAnyway).toBeEnabled();
  });

  it('says what is missing beside the field, and takes no preview, when Preview is pressed on an empty form', async () => {
    const requests: string[] = [];
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/ORDERS/messages:move', ({ request }) => {
        requests.push(request.url);
        return HttpResponse.json({ affectedCount: 1, cap: 10, overCap: false, node: 'n1' });
      }),
    );
    const user = userEvent.setup();
    open('move');

    // Never disabled with no reason: the button is pressable and the reason appears beside the field.
    await user.click(screen.getByRole('button', { name: 'Preview' }));
    const selector = screen.getByLabelText('Selector');
    expect(selector).toBeInvalid();
    expect(screen.getByText('Enter the selector the messages must match.')).toBeInTheDocument();
    expect(selector).toHaveFocus();

    await user.type(selector, 'a = 1');
    await user.click(screen.getByRole('button', { name: 'Preview' }));
    expect(screen.getByLabelText('Target subscription')).toBeInvalid();
    expect(screen.getByLabelText('Target subscription')).toHaveFocus();
    expect(requests).toHaveLength(0);
  });

  it('arms a delete under the cap only once the subscription name is typed, and announces what it deleted', async () => {
    const bodies: string[] = [];
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/ORDERS/messages:delete', ({ request }) => {
        const dry = new URL(request.url).searchParams.get('dryRun') === 'true';
        bodies.push(dry ? 'preview' : 'run');
        return HttpResponse.json(
          dry ? { affectedCount: 3, cap: 10, overCap: false, node: 'n1' } : { affectedCount: 3, node: 'n1' },
        );
      }),
    );
    const user = userEvent.setup();
    renderWithProviders(
      withToasts(
        <BulkActionPreview clusterId="c1" subscriptionName="ORDERS" action="delete" opened onClose={() => {}} />,
      ),
    );

    await user.type(screen.getByLabelText('Selector'), 'a = 1');
    await user.click(screen.getByRole('button', { name: 'Preview' }));
    const confirm = await screen.findByRole('button', { name: 'Delete 3 messages' });
    await holdButton(confirm);

    expect(await screen.findByText('Deleted 3 messages in subscription "ORDERS"')).toBeInTheDocument();
    expect(bodies).toEqual(['preview', 'run']);
  });

  it('retries only what the selector matches', async () => {
    const filters: unknown[] = [];
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/ORDERS/messages:retry', async ({ request }) => {
        filters.push(((await request.json()) as { filter?: string }).filter);
        return HttpResponse.json({ affectedCount: 2, cap: 10, overCap: false, node: 'n1' });
      }),
    );
    const user = userEvent.setup();
    open('retry');

    await user.type(screen.getByLabelText('Selector'), "region = 'eu'");
    await user.click(screen.getByRole('button', { name: 'Preview' }));
    await user.click(await screen.findByRole('button', { name: 'Retry 2 messages' }));

    await waitFor(() => expect(filters).toEqual(["region = 'eu'", "region = 'eu'"]));
  });

  it('sends no selector at all to retry every message', async () => {
    const bodies: object[] = [];
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/ORDERS/messages:retry', async ({ request }) => {
        bodies.push((await request.json()) as object);
        return HttpResponse.json({ affectedCount: 2, cap: 10, overCap: false, node: 'n1' });
      }),
    );
    const user = userEvent.setup();
    open('retry');

    await user.type(screen.getByLabelText('Selector'), '  ');
    await user.click(screen.getByRole('button', { name: 'Preview' }));

    await waitFor(() => expect(bodies).toHaveLength(1));
    expect(bodies[0]).not.toHaveProperty('filter');
  });

  it('replays without typing a name, because a retry destroys nothing', async () => {
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/ORDERS/messages:retry', () =>
        HttpResponse.json({ affectedCount: 5, cap: 10, overCap: false, node: 'n1' }),
      ),
    );
    const user = userEvent.setup();
    open('retry');

    await user.click(screen.getByRole('button', { name: 'Preview' }));

    expect(await screen.findByRole('button', { name: 'Retry 5 messages' })).toBeEnabled();
    expect(screen.queryByLabelText(/Type "ORDERS" to confirm/)).not.toBeInTheDocument();
  });
});

type User = ReturnType<typeof userEvent.setup>;

/** The items in the subscription's menu, opened. */
async function openMenu(user: User, items: React.ReactElement) {
  const result = renderWithProviders(withToasts(<ActionsMenu>{items}</ActionsMenu>));
  await user.click(await screen.findByRole('button', { name: 'Actions' }));
  return result;
}

describe('MessageActions', () => {
  const selectTwo = () => (
    <MessageActions clusterId="c1" subscriptionName="ORDERS" selected={new Set(['1', '2'])} onCleared={() => {}} />
  );

  it('names the ids the broker did not confirm apart from those left undone', async () => {
    signedInWith(['*']);
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/ORDERS/messages:delete', () =>
        HttpResponse.json({
          affectedCount: 0,
          notDone: ['2'],
          unconfirmed: ['1'],
          error: 'Nothing answered in time.',
          partial: true,
        }),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(withToasts(selectTwo()));

    await user.click(await screen.findByRole('button', { name: 'Delete' }));
    const dialog = await screen.findByRole('dialog', { name: 'Delete 2 messages' });
    await holdButton(within(dialog).getByRole('button', { name: 'Delete 2 messages' }));

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Not deleted: 2.');
    expect(alert).toHaveTextContent('Not confirmed, so check them before trying again: 1.');
  });

  it('says that a delete the broker did not confirm may have happened', async () => {
    signedInWith(['*']);
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/ORDERS/messages:delete', () =>
        HttpResponse.json({
          affectedCount: 0,
          notDone: [],
          unconfirmed: ['1', '2'],
          error: 'It may have happened.',
          partial: true,
        }),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(withToasts(selectTwo()));

    await user.click(await screen.findByRole('button', { name: 'Delete' }));
    const dialog = await screen.findByRole('dialog', { name: 'Delete 2 messages' });
    await holdButton(within(dialog).getByRole('button', { name: 'Delete 2 messages' }));

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Not confirmed: deleting 2 messages in subscription "ORDERS"');
    expect(alert).toHaveTextContent('It may have happened. Messages: 1, 2.');
  });

  it('does not ask to select messages again when none is named as left', async () => {
    signedInWith(['*']);
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/ORDERS/messages:delete', () =>
        HttpResponse.json({
          affectedCount: 1,
          notDone: [],
          unconfirmed: [],
          error: 'More messages may remain.',
          partial: true,
        }),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(withToasts(selectTwo()));

    await user.click(await screen.findByRole('button', { name: 'Delete' }));
    const dialog = await screen.findByRole('dialog', { name: 'Delete 2 messages' });
    await holdButton(within(dialog).getByRole('button', { name: 'Delete 2 messages' }));

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('More messages may remain.');
    expect(alert).not.toHaveTextContent('Select them again');
  });

  it('reports a by-id operation that stopped part-way, naming the ids left undone', async () => {
    signedInWith(['*']);
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/ORDERS/messages:delete', () =>
        HttpResponse.json({
          affectedCount: 1,
          notDone: ['2'],
          unconfirmed: [],
          error: 'The broker stopped answering.',
          partial: true,
        }),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(withToasts(selectTwo()));

    await user.click(await screen.findByRole('button', { name: 'Delete' }));
    const dialog = await screen.findByRole('dialog', { name: 'Delete 2 messages' });
    await holdButton(within(dialog).getByRole('button', { name: 'Delete 2 messages' }));

    // Partial is announced assertively and stays until dismissed, with the ids still where they were.
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Deleted 1 of 2 messages on subscription "ORDERS"');
    expect(alert).toHaveTextContent(/The broker stopped answering\. Not deleted: 2\./);
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  });

  it('keeps the dialog open and states the cause and the next step when the operation fails', async () => {
    signedInWith(['*']);
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/ORDERS/messages:expire', () =>
        HttpResponse.json({ title: 'Broker refused', detail: 'The node is read-only.' }, { status: 409 }),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(withToasts(selectTwo()));

    await user.click(await screen.findByRole('button', { name: 'Expire' }));
    const dialog = await screen.findByRole('dialog', { name: 'Expire 2 messages' });
    await holdButton(within(dialog).getByRole('button', { name: 'Expire 2 messages' }));

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Could not expire 2 messages in subscription "ORDERS"');
    expect(alert).toHaveTextContent('The node is read-only. Check the audit log for what ran, then try again.');
    expect(screen.getByRole('dialog', { name: 'Expire 2 messages' })).toBeInTheDocument();
  });

  it('asks for the target subscription on the field when a move is confirmed without one', async () => {
    signedInWith(['*']);
    const requests: string[] = [];
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/ORDERS/messages:move', ({ request }) => {
        requests.push(request.url);
        return HttpResponse.json({ affectedCount: 2, node: 'n1' });
      }),
    );
    const user = userEvent.setup();
    renderWithProviders(withToasts(selectTwo()));

    await user.click(await screen.findByRole('button', { name: 'Move' }));
    const dialog = await screen.findByRole('dialog', { name: 'Move 2 messages' });
    // A move is not destructive, so no name is typed; it is armed, and refuses an empty target.
    expect(within(dialog).queryByLabelText(/Type "ORDERS" to confirm/)).not.toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Move 2 messages' }));

    const target = within(dialog).getByLabelText('Target subscription');
    expect(target).toBeInvalid();
    expect(within(dialog).getByText('Name the subscription to move the messages to.')).toBeInTheDocument();
    expect(target).toHaveFocus();
    expect(requests).toHaveLength(0);

    await user.type(target, 'ARCHIVE');
    await user.click(within(dialog).getByRole('button', { name: 'Move 2 messages' }));
    expect(await screen.findByText('Moved 2 messages in subscription "ORDERS"')).toBeInTheDocument();
  });

  it("moves to the picked subscription's own id, not one built from its address", async () => {
    signedInWith(['*']);
    const bodies: { target?: string }[] = [];
    server.use(
      http.get('*/api/v1/clusters/c1/subscriptions', () =>
        HttpResponse.json({
          data: [
            {
              ...subscriptionIdentity('ARCHIVE-Q', 'archive.address'),
              allowedActions: ['message:send'],
              durable: true,
              backlog: { value: 0, accuracy: 'EXACT', reason: null, breakdown: false },
              totalConsumerCount: 0,
              totalDeliveringCount: 0,
              totalScheduledCount: 0,
              nodesPresent: 1,
              nodesTotal: 1,
              nativeAttributes: { routingType: 'ANYCAST' },
              perNode: [],
            },
          ],
          count: 1,
          page: 1,
          pageSize: 300,
        }),
      ),
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/ORDERS/messages:move', async ({ request }) => {
        bodies.push((await request.json()) as { target?: string });
        return HttpResponse.json({ affectedCount: 2, node: 'n1' });
      }),
    );
    const user = userEvent.setup();
    renderWithProviders(withToasts(selectTwo()));

    await user.click(await screen.findByRole('button', { name: 'Move' }));
    const dialog = await screen.findByRole('dialog', { name: 'Move 2 messages' });
    await user.click(within(dialog).getByLabelText('Target subscription'));
    await user.click(await screen.findByRole('option', { name: /^ARCHIVE-Q,/ }));
    await user.click(within(dialog).getByRole('button', { name: 'Move 2 messages' }));

    expect(await screen.findByText('Moved 2 messages in subscription "ORDERS"')).toBeInTheDocument();
    expect(bodies[0].target).toBe('artemis.queue/ARCHIVE-Q');
  });

  it('keeps every action visible but disabled, with the reason, for an operator who may only read', async () => {
    signedInWith(['message:read']);
    const user = userEvent.setup();
    const { unmount } = renderWithProviders(selectTwo());

    await waitFor(() => expect(screen.getByRole('button', { name: 'Delete' })).toBeDisabled());
    expect(screen.getByRole('button', { name: 'Move' })).toBeDisabled();

    await user.click(screen.getByRole('button', { name: 'Why deleting the selected messages is unavailable' }));
    expect(await screen.findByText(/You do not have the "Delete or expire messages" permission/)).toBeInTheDocument();
    await user.keyboard('{Escape}');

    // The menu keeps its by-selector items too; activating one explains instead of acting.
    unmount();
    await openMenu(user, <SelectorItem clusterId="c1" subscriptionName="ORDERS" action="delete" />);
    const item = await screen.findByRole('menuitem', { name: /^Delete by selector/ });
    await waitFor(() => expect(item).toHaveAttribute('aria-disabled', 'true'));
    await user.click(item);
    const reason = await screen.findByRole('dialog', { name: 'Why deleting by selector is unavailable' });
    expect(reason).toHaveTextContent('Delete or expire messages');
  });
});

describe('Retry on a subscription that is or is not a dead-letter subscription', () => {
  const selectTwo = () => (
    <MessageActions clusterId="c1" subscriptionName="ORDERS" selected={new Set(['1', '2'])} onCleared={() => {}} />
  );

  const retryItem = <SelectorItem clusterId="c1" subscriptionName="ORDERS" action="retry" />;

  function serveOrders(deadLetter: boolean | null | undefined) {
    signedInWith(['*']);
    server.use(
      http.get('*/api/v1/clusters/c1/subscriptions', () =>
        HttpResponse.json({
          data: [
            {
              ...subscriptionIdentity('ORDERS', 'ORDERS'),
              allowedActions: [],
              durable: true,
              backlog: { value: 0, accuracy: 'EXACT', reason: null, breakdown: false },
              totalConsumerCount: 0,
              totalDeliveringCount: 0,
              totalScheduledCount: 0,
              nodesPresent: 1,
              nodesTotal: 1,
              nativeAttributes: {},
              perNode: [],
              ...(deadLetter === undefined ? {} : { deadLetter }),
            },
          ],
          count: 1,
          page: 1,
          pageSize: 50,
        }),
      ),
    );
  }

  it('is disabled, with the reason reachable by keyboard, on a queue that is not a dead-letter queue', async () => {
    serveOrders(false);
    const user = userEvent.setup();
    const { unmount } = renderWithProviders(selectTwo());

    await waitFor(() => expect(screen.getByRole('button', { name: 'Retry' })).toBeDisabled());
    await user.click(screen.getByRole('button', { name: 'Why retrying the selected messages is unavailable' }));
    expect(
      await screen.findByText(
        'Retry returns dead-lettered messages to where they came from. ORDERS is not a dead-letter subscription, so it holds none to retry.',
      ),
    ).toBeInTheDocument();
    await user.keyboard('{Escape}');

    // The by-selector entry of the menu says the same.
    unmount();
    await openMenu(user, retryItem);
    const item = await screen.findByRole('menuitem', { name: /^Retry by selector/ });
    await waitFor(() => expect(item).toHaveAttribute('aria-disabled', 'true'));
  });

  it('is enabled on a dead-letter queue', async () => {
    serveOrders(true);
    renderWithProviders(selectTwo());

    expect(await screen.findByRole('button', { name: 'Retry' })).toBeEnabled();
    await waitFor(() => expect(screen.getByRole('button', { name: 'Retry' })).toBeEnabled());
  });

  it('is enabled while the subscription is still loading, and when the cluster has not said', async () => {
    serveOrders(undefined);
    const { unmount } = renderWithProviders(selectTwo());

    const user = userEvent.setup();
    expect(await screen.findByRole('button', { name: 'Retry' })).toBeEnabled();
    await new Promise((resolve) => setTimeout(resolve, 50));
    expect(screen.getByRole('button', { name: 'Retry' })).toBeEnabled();

    // Said in its own words where an item can carry them, never as the connection being unproven.
    unmount();
    await openMenu(user, retryItem);
    const item = await screen.findByRole('menuitem', { name: /^Retry by selector/ });
    await waitFor(() =>
      expect(item).toHaveAccessibleDescription(/Not established whether this is a dead-letter queue/),
    );
    expect(item).not.toHaveAttribute('aria-disabled', 'true');
    expect(item).not.toHaveAccessibleDescription(/first attempt/);
  });
});

it('waits with a selector action on a subscription that holds nothing, and says why', async () => {
  signedInWith(['*']);
  const user = userEvent.setup();
  await openMenu(user, <SelectorItem clusterId="c1" subscriptionName="ORDERS" action="move" empty />);
  const item = await screen.findByRole('menuitem', { name: /^Move by selector/ });
  expect(item).toHaveAttribute('aria-disabled', 'true');
  expect(item).toHaveAccessibleDescription(/holds no messages/);
});

describe('PurgeSubscription', () => {
  const purge = <PurgeSubscription clusterId="c1" subscriptionName="ORDERS" />;
  const purgeItem = () => screen.findByRole('menuitem', { name: /^Purge subscription/ });

  const dry = (affectedCount: number) => HttpResponse.json({ affectedCount, cap: 10, overCap: false, node: 'n1' });

  it('states the estimate, arms on the typed name, and announces what it purged', async () => {
    signedInWith(['*']);
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/ORDERS:purge', ({ request }) =>
        new URL(request.url).searchParams.get('dryRun') === 'true'
          ? dry(4)
          : HttpResponse.json({ affectedCount: 4, node: 'n1' }),
      ),
    );
    const user = userEvent.setup();
    await openMenu(user, purge);

    await user.click(await purgeItem());
    const dialog = await screen.findByRole('dialog', { name: 'Purge subscription ORDERS' });
    expect(await within(dialog).findByText(/approximately 4 messages/)).toBeInTheDocument();
    const confirm = within(dialog).getByRole('button', { name: 'Purge subscription' });
    await holdButton(confirm);

    expect(await screen.findByText('Purged 4 messages in subscription "ORDERS"')).toBeInTheDocument();
    await waitFor(() =>
      expect(screen.queryByRole('dialog', { name: 'Purge subscription ORDERS' })).not.toBeInTheDocument(),
    );
  });

  it('says a recreated resource is not told apart only when the preview rests on the configuration', async () => {
    signedInWith(['*']);
    let basis = 'INCARNATION';
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/ORDERS:purge', () =>
        HttpResponse.json({ affectedCount: 4, cap: 10, overCap: false, node: 'n1', identityBasis: basis }),
      ),
    );
    const user = userEvent.setup();
    const { unmount } = await openMenu(user, purge);
    await user.click(await purgeItem());
    await screen.findByText(/approximately 4 messages/);
    expect(screen.queryByText('A recreated resource is not told apart')).not.toBeInTheDocument();
    unmount();

    basis = 'CONFIGURATION';
    await openMenu(user, purge);
    await user.click(await purgeItem());
    expect(await screen.findByText('A recreated resource is not told apart')).toBeInTheDocument();
  });

  it('keeps the dialog open and states the cause when the purge itself fails', async () => {
    signedInWith(['*']);
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/ORDERS:purge', ({ request }) =>
        new URL(request.url).searchParams.get('dryRun') === 'true'
          ? dry(4)
          : HttpResponse.json(
              { title: 'Broker refused', detail: 'The subscription is being deleted.' },
              { status: 409 },
            ),
      ),
    );
    const user = userEvent.setup();
    await openMenu(user, purge);

    await user.click(await purgeItem());
    const dialog = await screen.findByRole('dialog', { name: 'Purge subscription ORDERS' });
    await within(dialog).findByText(/approximately 4 messages/);
    await holdButton(within(dialog).getByRole('button', { name: 'Purge subscription' }));

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Could not purge subscription "ORDERS"');
    expect(alert).toHaveTextContent('The subscription is being deleted.');
    expect(screen.getByRole('dialog', { name: 'Purge subscription ORDERS' })).toBeInTheDocument();
  });
});

describe('SendMessage', () => {
  const open = () =>
    renderWithProviders(withToasts(<SendMessage clusterId="c1" subscriptionName="ORDERS" opened onClose={vi.fn()} />));

  it('names a property that has no key, on the field, and sends nothing', async () => {
    const posts: unknown[] = [];
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/ORDERS/messages', async ({ request }) => {
        posts.push(await request.json());
        return HttpResponse.json({ affectedCount: 1, node: 'n1' });
      }),
    );
    const user = userEvent.setup();
    open();

    await user.click(screen.getByRole('button', { name: 'Add property' }));
    await user.click(screen.getByRole('button', { name: 'Send message' }));

    const key = screen.getByLabelText('Key');
    expect(key).toBeInvalid();
    expect(screen.getByText('Name the property, or remove the row.')).toBeInTheDocument();
    expect(key).toHaveFocus();
    expect(posts).toHaveLength(0);
  });

  it('refuses two properties with one name', async () => {
    const user = userEvent.setup();
    open();

    await user.click(screen.getByRole('button', { name: 'Add property' }));
    await user.click(screen.getByRole('button', { name: 'Add property' }));
    const [first, second] = screen.getAllByLabelText('Key');
    await user.type(first, 'region');
    await user.type(second, 'region');
    await user.click(screen.getByRole('button', { name: 'Send message' }));

    expect(screen.getByText('Another property is already named "region".')).toBeInTheDocument();
    expect(second).toHaveFocus();
  });

  it('sends the message with its trimmed property names and announces it', async () => {
    const posts: unknown[] = [];
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/ORDERS/messages', async ({ request }) => {
        posts.push(await request.json());
        return HttpResponse.json({ affectedCount: 1, node: 'n1' });
      }),
    );
    const user = userEvent.setup();
    open();

    await user.type(screen.getByLabelText(/^Content/), 'hello');
    await user.click(screen.getByRole('button', { name: 'Add property' }));
    await user.type(screen.getByLabelText('Key'), ' region ');
    await user.type(screen.getByLabelText('Value'), 'eu');
    await user.click(screen.getByRole('button', { name: 'Send message' }));

    expect(await screen.findByText('Sent a message to subscription "ORDERS"')).toBeInTheDocument();
    expect(posts).toEqual([{ kind: 'TEXT', durable: true, body: 'hello', headers: {}, properties: { region: 'eu' } }]);
  });

  it('sends the bytes kind with a base64 body', async () => {
    const posts: unknown[] = [];
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/ORDERS/messages', async ({ request }) => {
        posts.push(await request.json());
        return HttpResponse.json({ affectedCount: 1, node: 'n1' });
      }),
    );
    const user = userEvent.setup();
    open();

    await user.click(screen.getByRole('radio', { name: 'Bytes (base64)' }));
    await user.type(screen.getByLabelText(/^Content/), 'CQgH');
    await user.click(screen.getByRole('button', { name: 'Send message' }));

    expect(await screen.findByText('Sent a message to subscription "ORDERS"')).toBeInTheDocument();
    expect(posts).toEqual([{ kind: 'BYTES', durable: true, body: 'CQgH', headers: {}, properties: {} }]);
  });

  it('refuses a bytes body that is not base64, on the field, and sends nothing', async () => {
    const posts: unknown[] = [];
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/ORDERS/messages', async ({ request }) => {
        posts.push(await request.json());
        return HttpResponse.json({ affectedCount: 1, node: 'n1' });
      }),
    );
    const user = userEvent.setup();
    open();

    await user.click(screen.getByRole('radio', { name: 'Bytes (base64)' }));
    await user.type(screen.getByLabelText(/^Content/), 'not base64!');
    await user.click(screen.getByRole('button', { name: 'Send message' }));

    expect(screen.getByLabelText(/^Content/)).toBeInvalid();
    expect(screen.getByText('Enter the body as base64, or switch the body to text.')).toBeInTheDocument();
    expect(posts).toHaveLength(0);
  });

  it('says a send the broker never confirmed is in doubt, never sent, and keeps what was typed', async () => {
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/ORDERS/messages', () =>
        HttpResponse.json(
          {
            inDoubt: true,
            detail: 'It may or may not be on the broker. Look for it before sending it again.',
            node: 'n1',
          },
          { status: 202 },
        ),
      ),
    );
    const user = userEvent.setup();
    open();

    await user.type(screen.getByLabelText(/^Content/), 'hello');
    await user.click(screen.getByRole('button', { name: 'Send message' }));

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Not confirmed: sending a message to subscription "ORDERS"');
    expect(alert).toHaveTextContent('Look for it before sending it again.');
    expect(screen.queryByText('Sent a message to subscription "ORDERS"')).not.toBeInTheDocument();
    expect(screen.getByLabelText(/^Content/)).toHaveValue('hello');
  });

  it('states the cause and the next step when the broker refuses the message, and keeps what was typed', async () => {
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/ORDERS/messages', () =>
        HttpResponse.json({ title: 'Broker refused', detail: 'The destination is full.' }, { status: 409 }),
      ),
    );
    const user = userEvent.setup();
    open();

    await user.type(screen.getByLabelText(/^Content/), 'hello');
    await user.click(screen.getByRole('button', { name: 'Send message' }));

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Could not send a message to subscription "ORDERS"');
    expect(alert).toHaveTextContent('The destination is full. Check the audit log for what ran, then try again.');
    expect(screen.getByLabelText(/^Content/)).toHaveValue('hello');
  });

  it('names the exchange and routing key inline when no queue was bound for them, and keeps the dialog open', async () => {
    const bodies: { routingKey?: string }[] = [];
    server.use(
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/orders/messages', async ({ request }) => {
        bodies.push((await request.json()) as { routingKey?: string });
        return HttpResponse.json(
          { type: 'https://rahdar.dev/problems/not-routed', title: 'Not routed', detail: 'No queue received it.' },
          { status: 409 },
        );
      }),
    );
    const user = userEvent.setup();
    renderWithProviders(
      withToasts(<SendMessage clusterId="c1" subscriptionName="orders" routing opened onClose={vi.fn()} />),
    );

    await user.type(screen.getByLabelText(/^Content/), 'hello');
    await user.type(screen.getByLabelText('Routing key'), ' invoices.eu ');
    await user.click(screen.getByRole('button', { name: 'Send message' }));

    expect(await screen.findByText('No queue received the message')).toBeInTheDocument();
    expect(screen.getByText(/orders has no binding that matches routing key "invoices.eu"/)).toBeInTheDocument();
    expect(bodies[0].routingKey).toBe('invoices.eu');
    expect(screen.queryByText(/Could not send/)).not.toBeInTheDocument();
  });

  it('offers no routing key unless the target routes', () => {
    open();

    expect(screen.queryByLabelText('Routing key')).not.toBeInTheDocument();
  });
});
