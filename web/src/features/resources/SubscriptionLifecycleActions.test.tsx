import { ARTEMIS_KINDS, ARTEMIS_SYSTEM, RABBITMQ_SYSTEM, subscriptionIdentity } from '../../test/wire.ts';
import type { ReactNode } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { ledger } from '../../test/features.ts';
import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import type { SubscriptionView } from './api.ts';
import { SubscriptionLifecycleActions } from './SubscriptionLifecycleActions.tsx';
import { holdButton, holdByKeyboard } from '../../test/hold.ts';

// Rendered alone, without the router its page has.
vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  Link: ({ to, children }: { to: string; children: ReactNode }) => <a href={to}>{children}</a>,
}));

type Write = 'AVAILABLE' | 'UNKNOWN' | { state: 'UNAVAILABLE' | 'REFUSED'; reason: string };

function features(write: Write) {
  const state = typeof write === 'string' ? write : write.state;
  const reason = typeof write === 'string' ? '' : write.reason;
  return ledger({
    'subscriptions.manage': { state, access: 'WRITE', label: 'Change subscriptions', reason },
  });
}

/** The cluster detail carries the feature ledger the controls gate on. */
function clusterHandler(
  write: Write,
  system: { id: string; name: string } = ARTEMIS_SYSTEM,
  kinds: object[] = ARTEMIS_KINDS,
) {
  return http.get('*/api/v1/clusters/c1', () =>
    HttpResponse.json({
      id: 'c1',
      name: 'c1',
      description: null,
      system,
      topology: { nodes: [] },
      kinds,
      features: features(write),
      health: { level: 'OK', reasons: [] },
      environmentId: null,
    }),
  );
}

/** An admin with every grant, so the permission gate never masks the capability gate. */
function meHandler(permissions: string[] = ['*']) {
  return http.get('*/api/v1/auth/me', () =>
    HttpResponse.json({
      id: 'u1',
      username: 'admin',
      mustChangePassword: false,
      grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions }],
    }),
  );
}

function subscription(over: Partial<SubscriptionView> = {}): SubscriptionView {
  return {
    ...subscriptionIdentity('orders', 'orders.addr'),
    allowedActions: [
      'subscription:read',
      'subscription:pause',
      'subscription:update',
      'subscription:delete',
      'subscription:purge',
      'message:read',
      'message:move',
    ],
    durable: true,
    backlog: { value: 12, accuracy: 'EXACT', reason: null, breakdown: false },
    totalConsumerCount: 0,
    totalDeliveringCount: 0,
    totalScheduledCount: 0,
    nodesPresent: 1,
    nodesTotal: 1,
    paused: false,
    perNode: [
      {
        nodeId: 'n1',
        nodeName: 'node-a',
        stale: false,
        lastSeenAt: null,
        messageCount: 12,
        consumerCount: 0,
        deliveringCount: 0,
        scheduledCount: 0,
        paused: false,
      },
    ],
    ...over,
  } as SubscriptionView;
}

function Harness() {
  return <SubscriptionLifecycleActions clusterId="c1" subscription={subscription()} onClose={() => {}} />;
}

describe('SubscriptionLifecycleActions feature gating', () => {
  it('offers the actions and states the uncertainty when the capability is unknown', async () => {
    server.use(meHandler(), clusterHandler('UNKNOWN'));
    renderWithProviders(<Harness />);

    // The uncertainty is stated once the capability ledger has loaded...
    expect(await screen.findByText(/has not yet seen a management write on this connection/i)).toBeInTheDocument();
    // ...and absence of evidence still does not block the operator.
    expect(screen.getByRole('button', { name: 'Delete subscription' })).toBeEnabled();
    expect(screen.getByRole('button', { name: 'Pause' })).toBeEnabled();
  });

  it('keeps the actions, disabled with why and where the grant is, when the broker refuses the account', async () => {
    const user = userEvent.setup();
    server.use(meHandler(), clusterHandler({ state: 'REFUSED', reason: 'The broker refused this for the account.' }));
    renderWithProviders(<Harness />);

    await waitFor(() => expect(screen.getByRole('button', { name: 'Delete subscription' })).toBeDisabled());
    expect(screen.getByRole('button', { name: 'Pause' })).toBeDisabled();
    await user.click(screen.getByRole('button', { name: 'Why deleting this subscription is unavailable' }));

    expect(await screen.findByText('The broker refused this for the account.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'See what to grant' })).toHaveAttribute(
      'href',
      expect.stringContaining('feature=subscriptions.manage'),
    );
  });

  it('leaves the actions out when the cluster cannot do them, since Supported features says why', async () => {
    server.use(
      meHandler(),
      clusterHandler({ state: 'UNAVAILABLE', reason: 'The broker refused a management write for these credentials.' }),
    );
    renderWithProviders(<Harness />);

    await waitFor(() => expect(screen.queryByRole('button', { name: 'Delete subscription' })).not.toBeInTheDocument());
    expect(
      screen.queryByRole('button', { name: /Why deleting this subscription is unavailable/ }),
    ).not.toBeInTheDocument();
  });

  it('hides Pause, Edit and the others a kind has no verb for, and offers the rest', async () => {
    // A kind that can be deleted and nothing else, such as an ActiveMQ Classic queue.
    const kinds = ARTEMIS_KINDS.map((k) => (k.id === 'artemis.queue' ? { ...k, verbs: ['create', 'delete'] } : k));
    server.use(meHandler(), clusterHandler('AVAILABLE', ARTEMIS_SYSTEM, kinds));
    renderWithProviders(<Harness />);

    // Offered while the cluster's kinds are still unknown, and settled once they arrive.
    await waitFor(() => expect(screen.queryByRole('button', { name: 'Pause' })).not.toBeInTheDocument());
    expect(screen.getByRole('button', { name: 'Delete subscription' })).toBeEnabled();
    expect(screen.queryByRole('button', { name: 'Resume' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Edit' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Why (pausing|editing)/ })).not.toBeInTheDocument();
  });

  it('hides an action the caller cannot take anywhere on the cluster', async () => {
    // Every lifecycle permission except delete, held on the cluster itself: delete is not theirs to be offered.
    server.use(
      meHandler(['subscription:create', 'subscription:update', 'subscription:pause', 'cluster:read']),
      clusterHandler('AVAILABLE'),
    );
    renderWithProviders(<Harness />);

    await waitFor(() => expect(screen.queryByRole('button', { name: 'Delete subscription' })).not.toBeInTheDocument());
    expect(screen.getByRole('button', { name: 'Pause' })).toBeEnabled();
    expect(
      screen.queryByRole('button', { name: 'Why deleting this subscription is unavailable' }),
    ).not.toBeInTheDocument();
  });

  describe('for a team member on a subscription the team does not own', () => {
    /** Holds pause, edit and delete through teams somewhere on the cluster, and on this subscription only pause. */
    function teamAccess() {
      return http.get('*/api/v1/me/access', ({ request }) => {
        const clusterId = new URL(request.url).searchParams.get('clusterId');
        return HttpResponse.json({
          permissions: [],
          anywhere: ['subscription:pause', 'subscription:update', 'subscription:delete'],
          canSeeCluster: clusterId ? true : null,
          teams: [],
          createPatterns: { subscription: [], destination: [] },
        });
      });
    }

    function SharedSubscription() {
      return (
        <SubscriptionLifecycleActions
          clusterId="c1"
          subscription={subscription({
            allowedActions: ['subscription:read', 'subscription:pause'],
            ownerTeam: { id: 't1', name: 'Orders' },
          })}
          onClose={() => {}}
        />
      );
    }

    it('shows the others disabled, naming the permission and the team to ask', async () => {
      server.use(teamAccess(), clusterHandler('AVAILABLE'));
      const user = userEvent.setup();
      renderWithProviders(<SharedSubscription />);

      await waitFor(() => expect(screen.getByRole('button', { name: 'Delete subscription' })).toBeDisabled());
      expect(screen.getByRole('button', { name: 'Pause' })).toBeEnabled();

      await user.click(screen.getByRole('button', { name: 'Why deleting this subscription is unavailable' }));
      expect(
        await screen.findByText(
          'You do not have the "Destroy subscriptions and destinations" permission (subscription:delete) on this subscription. Ask an admin of team Orders.',
        ),
      ).toBeInTheDocument();
    });

    it('puts the reason one Tab from the enabled control, and opens it from the keyboard', async () => {
      server.use(teamAccess(), clusterHandler('AVAILABLE'));
      const user = userEvent.setup();
      renderWithProviders(<SharedSubscription />);

      await waitFor(() => expect(screen.getByRole('button', { name: 'Edit' })).toBeDisabled());
      screen.getByRole('button', { name: 'Pause' }).focus();
      // The disabled Edit takes no focus; the control beside it that carries its reason does.
      await user.tab();
      expect(screen.getByRole('button', { name: 'Why editing this subscription is unavailable' })).toHaveFocus();

      await user.keyboard('{Enter}');
      expect(
        await screen.findByText(/\(subscription:update\) on this subscription\. Ask an admin of team Orders\./),
      ).toBeInTheDocument();
    });

    it('points at a platform administrator when no team owns the subscription', async () => {
      server.use(teamAccess(), clusterHandler('AVAILABLE'));
      const user = userEvent.setup();
      renderWithProviders(
        <SubscriptionLifecycleActions
          clusterId="c1"
          subscription={subscription({ allowedActions: ['subscription:read'] })}
          onClose={() => {}}
        />,
      );

      await user.click(await screen.findByRole('button', { name: 'Why deleting this subscription is unavailable' }));
      expect(await screen.findByText(/Ask a platform administrator\./)).toBeInTheDocument();
    });
  });
});

describe('the destructive flow is keyboard-complete', () => {
  it('opens on a preview, arms only on the typed name, and closes on escape', async () => {
    server.use(
      meHandler(),
      clusterHandler('AVAILABLE'),
      http.delete('*/api/v1/clusters/c1/resources/artemis.queue/orders', () =>
        HttpResponse.json({
          dryRun: true,
          cap: 1000,
          overCap: false,
          partial: false,
          totalAffected: 12,
          nodes: [{ nodeId: 'n1', nodeName: 'node-a', status: 'WOULD_APPLY', affected: 12, error: null }],
        }),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(<Harness />);

    // Wait for the gate to settle so the control is the real, ungated button.
    await waitFor(() => expect(screen.getByRole('button', { name: 'Delete subscription' })).toBeEnabled());
    await user.click(screen.getByRole('button', { name: 'Delete subscription' }));

    const dialog = await screen.findByRole('dialog');
    // The blast radius is named before the confirmation can arm.
    expect(await within(dialog).findByText('would destroy 12 messages')).toBeInTheDocument();
    expect(within(dialog).getByText('node-a')).toBeInTheDocument();

    const confirm = within(dialog).getByRole('button', { name: 'Delete this subscription' });
    await waitFor(() => expect(confirm).toBeEnabled());

    await user.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  });

  it('says a recreated resource is not told apart when the preview rests on the configuration', async () => {
    server.use(
      meHandler(),
      clusterHandler('AVAILABLE'),
      http.delete('*/api/v1/clusters/c1/resources/artemis.queue/orders', () =>
        HttpResponse.json({
          dryRun: true,
          cap: 1000,
          overCap: false,
          partial: false,
          totalAffected: 12,
          identityBasis: 'CONFIGURATION',
          nodes: [{ nodeId: 'n1', nodeName: 'node-a', status: 'WOULD_APPLY', affected: 12, error: null }],
        }),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(<Harness />);

    await waitFor(() => expect(screen.getByRole('button', { name: 'Delete subscription' })).toBeEnabled());
    await user.click(screen.getByRole('button', { name: 'Delete subscription' }));

    const dialog = await screen.findByRole('dialog');
    expect(await within(dialog).findByText('A recreated resource is not told apart')).toBeInTheDocument();
    // Stated once: the preview's node carries no copy of it.
    expect(within(dialog).getAllByText(/does not tell a recreated resource apart/)).toHaveLength(1);
  });

  it.each([
    ['artemis', ARTEMIS_SYSTEM, true],
    ['rabbitmq', RABBITMQ_SYSTEM, false],
  ])('states the forward route only where the system has them (%s)', async (_name, system, stated) => {
    server.use(
      meHandler(),
      clusterHandler('AVAILABLE', system),
      http.delete('*/api/v1/clusters/c1/resources/artemis.queue/orders', () =>
        HttpResponse.json({
          dryRun: true,
          cap: 1000,
          overCap: false,
          partial: false,
          totalAffected: 12,
          identityBasis: 'INCARNATION',
          nodes: [{ nodeId: 'n1', nodeName: 'node-a', status: 'WOULD_APPLY', affected: 12, error: null }],
        }),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(<Harness />);

    await waitFor(() => expect(screen.getByRole('button', { name: 'Delete subscription' })).toBeEnabled());
    await user.click(screen.getByRole('button', { name: 'Delete subscription' }));

    const dialog = await screen.findByRole('dialog');
    expect(await within(dialog).findByText('would destroy 12 messages')).toBeInTheDocument();
    const route = within(dialog).queryByText(/forward route into this subscription/);
    if (stated) expect(route).toBeInTheDocument();
    else expect(route).not.toBeInTheDocument();
  });

  it('names the consumers and dependent diverts, and disconnects only when asked, by keyboard alone', async () => {
    const urls: string[] = [];
    server.use(
      meHandler(),
      clusterHandler('AVAILABLE'),
      http.delete('*/api/v1/clusters/c1/resources/artemis.queue/orders', ({ request }) => {
        const url = new URL(request.url);
        urls.push(url.search);
        const dryRun = url.searchParams.get('dryRun') === 'true';
        const disconnect = url.searchParams.get('disconnectConsumers') === 'true';
        const note =
          "2 consumers will be disconnected. Removed with the subscription, because they forward into 'orders.addr'" +
          " and this is its last subscription: 'feed' (incoming → orders.addr, routing name feed, routing type STRIP).";
        const node = !disconnect
          ? {
              nodeId: 'n1',
              nodeName: 'node-a',
              status: 'FAILED',
              affected: null,
              error: "Subscription 'orders' has 2 consumers attached on this node. Delete with disconnectConsumers.",
            }
          : {
              nodeId: 'n1',
              nodeName: 'node-a',
              status: dryRun ? 'WOULD_APPLY' : 'APPLIED',
              affected: 12,
              error: note,
            };
        return HttpResponse.json({
          dryRun,
          cap: 1000,
          overCap: false,
          partial: false,
          totalAffected: node.affected ?? 0,
          nodes: [node],
        });
      }),
    );
    const user = userEvent.setup();
    renderWithProviders(
      <SubscriptionLifecycleActions
        clusterId="c1"
        subscription={subscription({ totalConsumerCount: 2 })}
        onClose={() => {}}
      />,
    );

    const trigger = screen.getByRole('button', { name: 'Delete subscription' });
    await waitFor(() => expect(trigger).toBeEnabled());
    trigger.focus();
    await user.keyboard('{Enter}');

    const dialog = await screen.findByRole('dialog');
    await waitFor(() => expect(dialog).toContainElement(document.activeElement as HTMLElement));
    // Without the flag, the preview says why the node would refuse.
    expect(await within(dialog).findByText(/has 2 consumers attached/)).toBeInTheDocument();
    // The headline agrees with the row: a refused node is not one the delete would apply to.
    expect(within(dialog).getByText('Would apply to 0 of 1 nodes, 1 refused')).toBeInTheDocument();

    const disconnect = within(dialog).getByRole('checkbox', { name: /Disconnect this subscription's consumers/ });
    disconnect.focus();
    await user.keyboard(' ');
    expect(disconnect).toBeChecked();

    // The preview is taken again with the flag, and names the divert that goes with the subscription.
    expect(await within(dialog).findByText(/'feed' \(incoming → orders\.addr/)).toBeInTheDocument();
    expect(urls.at(-1)).toContain('disconnectConsumers=true');
    expect(urls.at(-1)).toContain('dryRun=true');

    await holdByKeyboard(within(dialog).getByRole('button', { name: 'Delete this subscription' }));

    const result = await screen.findByRole('dialog', { name: /result of deleting orders/i });
    expect(await within(result).findByText('applied')).toBeInTheDocument();
    expect(urls.at(-1)).toContain('dryRun=false');
    expect(urls.at(-1)).toContain('disconnectConsumers=true');

    await user.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    await waitFor(() => expect(trigger).toHaveFocus());
  });

  it('keeps the consumer choice locked while the delete is in flight, so its result is never lost', async () => {
    let release: () => void = () => {};
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    server.use(
      meHandler(),
      clusterHandler('AVAILABLE'),
      http.delete('*/api/v1/clusters/c1/resources/artemis.queue/orders', async ({ request }) => {
        const dryRun = new URL(request.url).searchParams.get('dryRun') === 'true';
        if (!dryRun) await gate;
        return HttpResponse.json({
          dryRun,
          cap: 1000,
          overCap: false,
          partial: false,
          totalAffected: 12,
          nodes: [
            {
              nodeId: 'n1',
              nodeName: 'node-a',
              status: dryRun ? 'WOULD_APPLY' : 'APPLIED',
              affected: 12,
              error: null,
            },
          ],
        });
      }),
    );
    const user = userEvent.setup();
    renderWithProviders(<Harness />);

    await waitFor(() => expect(screen.getByRole('button', { name: 'Delete subscription' })).toBeEnabled());
    await user.click(screen.getByRole('button', { name: 'Delete subscription' }));
    const dialog = await screen.findByRole('dialog');
    expect(await within(dialog).findByText('would destroy 12 messages')).toBeInTheDocument();

    await holdButton(within(dialog).getByRole('button', { name: 'Delete this subscription' }));

    const disconnect = within(dialog).getByRole('checkbox', { name: /Disconnect this subscription's consumers/ });
    await waitFor(() => expect(disconnect).toBeDisabled());
    await user.click(disconnect);

    release();
    const result = await screen.findByRole('dialog', { name: /result of deleting orders/i });
    expect(await within(result).findByText('applied')).toBeInTheDocument();
    expect(within(result).getByText('destroyed 12 messages')).toBeInTheDocument();
  });
});

describe('a delete that failed everywhere', () => {
  it('leaves the subscription open instead of closing it as though the subscription were gone', async () => {
    server.use(
      meHandler(),
      clusterHandler('AVAILABLE'),
      http.delete('*/api/v1/clusters/c1/resources/artemis.queue/orders', ({ request }) => {
        const dryRun = new URL(request.url).searchParams.get('dryRun') === 'true';
        return HttpResponse.json({
          dryRun,
          cap: 1000,
          overCap: false,
          // Every node failed, so the run is not partial — and the subscription is still there.
          partial: false,
          totalAffected: dryRun ? 12 : 0,
          nodes: [
            {
              nodeId: 'n1',
              nodeName: 'node-a',
              status: dryRun ? 'WOULD_APPLY' : 'FAILED',
              affected: dryRun ? 12 : null,
              error: dryRun ? null : 'The broker did not answer in time.',
            },
          ],
        });
      }),
    );
    const user = userEvent.setup();
    const onClose = vi.fn();
    renderWithProviders(
      <SubscriptionLifecycleActions clusterId="c1" subscription={subscription()} onClose={onClose} />,
    );

    await waitFor(() => expect(screen.getByRole('button', { name: 'Delete subscription' })).toBeEnabled());
    await user.click(screen.getByRole('button', { name: 'Delete subscription' }));

    const dialog = await screen.findByRole('dialog');
    expect(await within(dialog).findByText('would destroy 12 messages')).toBeInTheDocument();
    await holdButton(within(dialog).getByRole('button', { name: 'Delete this subscription' }));

    const result = await screen.findByRole('dialog', { name: /result of deleting orders/i });
    expect(await within(result).findByText('Failed on every node')).toBeInTheDocument();
    await user.click(within(result).getByRole('button', { name: 'Close' }));

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(onClose).not.toHaveBeenCalled();
  });
});

describe('a delete no node was live for', () => {
  it('leaves the subscription open, because nothing was deleted', async () => {
    server.use(
      meHandler(),
      clusterHandler('AVAILABLE'),
      http.delete('*/api/v1/clusters/c1/resources/artemis.queue/orders', ({ request }) => {
        const dryRun = new URL(request.url).searchParams.get('dryRun') === 'true';
        return HttpResponse.json({
          dryRun,
          cap: 1000,
          overCap: false,
          // Nothing settled anywhere, so the server does not call this partial either.
          partial: false,
          totalAffected: dryRun ? 12 : 0,
          nodes: [
            {
              nodeId: 'n1',
              nodeName: 'node-a',
              status: dryRun ? 'WOULD_APPLY' : 'SKIPPED_NOT_LIVE',
              affected: dryRun ? 12 : null,
              error: null,
            },
          ],
        });
      }),
    );
    const user = userEvent.setup();
    const onClose = vi.fn();
    renderWithProviders(
      <SubscriptionLifecycleActions clusterId="c1" subscription={subscription()} onClose={onClose} />,
    );

    await waitFor(() => expect(screen.getByRole('button', { name: 'Delete subscription' })).toBeEnabled());
    await user.click(screen.getByRole('button', { name: 'Delete subscription' }));

    const dialog = await screen.findByRole('dialog');
    expect(await within(dialog).findByText('would destroy 12 messages')).toBeInTheDocument();
    await holdButton(within(dialog).getByRole('button', { name: 'Delete this subscription' }));

    const result = await screen.findByRole('dialog', { name: /result of deleting orders/i });
    expect(await within(result).findByText('No node was live, so nothing was applied')).toBeInTheDocument();
    await user.click(within(result).getByRole('button', { name: 'Close' }));

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(onClose).not.toHaveBeenCalled();
  });
});

describe('the edit form', () => {
  /** What the broker reports for the subscription, and what a PATCH is sent as. */
  function editHandlers(values: Record<string, unknown>, onPatch?: (body: unknown) => void) {
    let current = { ...values };
    return [
      clusterHandler('AVAILABLE'),
      meHandler(),
      http.get('*/api/v1/clusters/c1/resources/artemis.queue/orders', () =>
        HttpResponse.json({
          ...subscriptionIdentity('orders', 'orders.addr'),
          nodes: [{ nodeId: 'n1', nodeName: 'node-a', values: current, unavailableReason: null }],
        }),
      ),
      http.patch('*/api/v1/clusters/c1/resources/artemis.queue/orders', async ({ request }) => {
        const body = (await request.json()) as { attributes?: Record<string, unknown> };
        onPatch?.(body);
        if (body.attributes?.maxConsumers !== undefined)
          current = { ...current, 'max-consumers': body.attributes.maxConsumers };
        return HttpResponse.json({
          dryRun: false,
          cap: 1000,
          overCap: false,
          partial: false,
          totalAffected: 1,
          nodes: [{ nodeId: 'n1', nodeName: 'node-a', status: 'APPLIED', affected: null, error: null }],
        });
      }),
    ];
  }

  it('states no destination for a subscription that is bound to none', async () => {
    server.use(...editHandlers({ 'max-consumers': -1, 'ring-size': -1, 'filter-string': null }, vi.fn()));
    const user = userEvent.setup();
    renderWithProviders(
      <SubscriptionLifecycleActions
        clusterId="c1"
        subscription={subscription({ destination: null })}
        onClose={() => {}}
      />,
    );

    await user.click(await screen.findByRole('button', { name: 'Edit' }));
    const dialog = await screen.findByRole('dialog', { name: /Edit orders/ });
    expect(within(dialog).getByText('Routing type')).toBeInTheDocument();
    expect(within(dialog).queryByText('Destination')).not.toBeInTheDocument();
  });

  it('opens on what the subscription runs, sends only what changed, and shows the applied value again', async () => {
    const patched = vi.fn();
    server.use(...editHandlers({ 'max-consumers': -1, 'ring-size': -1, 'filter-string': null }, patched));
    const user = userEvent.setup();
    renderWithProviders(<Harness />);

    await user.click(await screen.findByRole('button', { name: 'Edit' }));
    const dialog = await screen.findByRole('dialog', { name: /Edit orders/ });
    // Seeded from the broker, not blank: the operator edits what is there.
    const consumers = await within(dialog).findByRole('textbox', { name: /Max consumers/ });
    await waitFor(() => expect(consumers).toHaveValue('-1'));
    // Nothing changed yet, so there is nothing to apply.
    expect(within(dialog).getByRole('button', { name: 'Apply' })).toBeDisabled();

    await user.clear(consumers);
    await user.type(consumers, '4');
    await user.click(within(dialog).getByRole('button', { name: 'Apply' }));

    // The outcome is stated per node, and the form now shows what was written.
    expect(await within(dialog).findByText(/Applied to all 1 node/)).toBeInTheDocument();
    await waitFor(() => expect(consumers).toHaveValue('4'));
    // Only the field the operator changed is sent; the rest is left to the merge.
    expect(patched).toHaveBeenCalledTimes(1);
    expect(patched.mock.calls[0][0]).toMatchObject({ attributes: { maxConsumers: 4 } });
    expect((patched.mock.calls[0][0] as { attributes: Record<string, unknown> }).attributes.ringSize).toBeUndefined();
  });
});

describe('a pause the broker refused', () => {
  it('states the cause and the next step, and the control is usable again', async () => {
    server.use(
      meHandler(),
      clusterHandler('AVAILABLE'),
      http.post('*/api/v1/clusters/c1/resources/artemis.queue/orders:pause', () =>
        HttpResponse.json({ title: 'Pause failed', detail: 'node-a did not answer.' }, { status: 502 }),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(<Harness />);

    const pause = await screen.findByRole('button', { name: 'Pause' });
    await user.click(pause);

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Rahdar failed to complete the request');
    expect(alert).toHaveTextContent('node-a did not answer.');
    expect(alert).toHaveTextContent('Retry.');
    expect(screen.getByRole('button', { name: 'Pause' })).toBeEnabled();
  });
});

describe('the delete result', () => {
  it('replaces the confirmation with the result in the same dialog, and hands focus back to the Delete button', async () => {
    server.use(
      meHandler(),
      clusterHandler('AVAILABLE'),
      http.delete('*/api/v1/clusters/c1/resources/artemis.queue/orders', ({ request }) => {
        const dryRun = new URL(request.url).searchParams.get('dryRun') === 'true';
        return HttpResponse.json({
          dryRun,
          cap: 1000,
          overCap: false,
          partial: true,
          totalAffected: 12,
          nodes: [
            { nodeId: 'a', nodeName: 'node-a', status: dryRun ? 'WOULD_APPLY' : 'APPLIED', affected: 12, error: null },
            { nodeId: 'b', nodeName: 'node-b', status: 'FAILED', affected: null, error: 'node-b refused' },
          ],
        });
      }),
    );
    const user = userEvent.setup();
    renderWithProviders(<Harness />);

    const trigger = await screen.findByRole('button', { name: 'Delete subscription' });
    await user.click(trigger);
    const confirmation = await screen.findByRole('dialog', { name: 'Delete orders' });
    await holdButton(within(confirmation).getByRole('button', { name: 'Delete this subscription' }));

    // Partial is read per node, where the typed confirmation was.
    const result = await screen.findByRole('dialog', { name: 'Result of deleting orders' });
    expect(within(result).getByText('Applied to some nodes and not others')).toBeInTheDocument();
    expect(within(result).getByText('node-b refused')).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('textbox')).not.toBeInTheDocument());

    await user.click(within(result).getByRole('button', { name: 'Close' }));
    await waitFor(() => expect(trigger).toHaveFocus());
  });
});
