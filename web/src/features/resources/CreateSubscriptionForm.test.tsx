import { describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { notify } from '../../ui/notify.ts';
import { CreateSubscriptionForm } from './CreateSubscriptionForm.tsx';

function emptySubscriptions() {
  return http.get('*/api/v1/clusters/c1/subscriptions', () =>
    HttpResponse.json({ data: [], count: 0, page: 1, pageSize: 300 }),
  );
}

/** Signed in with every grant, so the name is not held to a team's patterns. */
function admin() {
  return http.get('*/api/v1/auth/me', () =>
    HttpResponse.json({
      id: 'u1',
      username: 'admin',
      mustChangePassword: false,
      grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['*'] }],
    }),
  );
}

/** A team member: nothing is granted on the cluster, and a team lets them create under these patterns. */
function teamMember(createPatterns: { subscription: string[]; destination: string[] }) {
  return http.get('*/api/v1/me/access', ({ request }) => {
    const clusterId = new URL(request.url).searchParams.get('clusterId');
    return HttpResponse.json({
      permissions: [],
      anywhere: ['subscription:create', 'destination:create'],
      canSeeCluster: clusterId ? true : null,
      teams: [],
      createPatterns,
    });
  });
}

function Harness() {
  return <CreateSubscriptionForm clusterId="c1" opened onClose={() => {}} />;
}

describe('CreateSubscriptionForm', () => {
  it('labels every field visibly rather than relying on a placeholder', async () => {
    server.use(emptySubscriptions());
    renderWithProviders(<Harness />);

    expect(await screen.findByRole('textbox', { name: /destination/i })).toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: /^name/i })).toBeInTheDocument();
    expect(screen.getByRole('radiogroup', { name: /routing type/i })).toBeInTheDocument();
    expect(screen.getByRole('switch', { name: /durable/i })).toBeInTheDocument();
  });

  it('validates a required field when the operator leaves it, before any submit', async () => {
    server.use(emptySubscriptions());
    const user = userEvent.setup();
    renderWithProviders(<Harness />);

    const name = await screen.findByRole('textbox', { name: /^name/i });
    await user.click(name);
    await user.tab();

    expect(await screen.findByText('Name the subscription.')).toBeInTheDocument();
  });

  it('says what a routing type does, that it cannot be changed, and what durable keeps', async () => {
    server.use(emptySubscriptions());
    renderWithProviders(<Harness />);

    expect(await screen.findByRole('radiogroup', { name: 'Routing type' })).toHaveAccessibleDescription(
      /Anycast .* one subscription .* multicast to every one\. It cannot be changed later\./,
    );
    expect(screen.getByRole('switch', { name: /^Durable/ })).toHaveAccessibleDescription(
      /Kept when the broker restarts/,
    );
  });

  it('keeps submit enabled and explains the problem on activation, never silently disabled', async () => {
    server.use(emptySubscriptions());
    const user = userEvent.setup();
    renderWithProviders(<Harness />);

    const create = await screen.findByRole('button', { name: 'Create subscription' });
    expect(create).toBeEnabled();

    await user.click(create);

    // It reported what is wrong rather than doing nothing.
    expect(await screen.findByText('Name the subscription.')).toBeInTheDocument();
    expect(screen.getByText('Fix the fields above to continue.')).toBeInTheDocument();
  });

  it('moves focus to the first invalid field on a rejected submit', async () => {
    server.use(emptySubscriptions());
    const user = userEvent.setup();
    renderWithProviders(<Harness />);

    await user.click(await screen.findByRole('button', { name: 'Create subscription' }));

    // Destination is the first field, so it is the one that gets focus.
    await waitFor(() => expect(screen.getByRole('textbox', { name: /destination/i })).toHaveFocus());
  });

  it('previews the per-node outcome without creating anything', async () => {
    server.use(
      admin(),
      emptySubscriptions(),
      http.post('*/api/v1/clusters/c1/subscriptions', ({ request }) => {
        const url = new URL(request.url);
        expect(url.searchParams.get('dryRun')).toBe('true');
        return HttpResponse.json({
          dryRun: true,
          cap: 1000,
          overCap: false,
          partial: false,
          totalAffected: 0,
          nodes: [
            { nodeId: 'a', nodeName: 'node-a', status: 'WOULD_APPLY', affected: null, error: null },
            {
              nodeId: 'b',
              nodeName: 'node-b',
              status: 'SKIPPED_NOT_LIVE',
              affected: null,
              error: null,
            },
          ],
        });
      }),
    );
    const user = userEvent.setup();
    renderWithProviders(<Harness />);

    await user.type(await screen.findByRole('textbox', { name: /destination/i }), 'orders');
    await user.type(screen.getByRole('textbox', { name: /^name/i }), 'orders');
    await user.click(screen.getByRole('button', { name: 'Preview' }));

    expect(await screen.findByText('Would apply to 1 of 2 nodes, 1 not live and will be skipped')).toBeInTheDocument();
    expect(screen.getByText('Nothing is created yet. This would happen:')).toBeInTheDocument();
  });

  it('sends autoCreateAddress, the key the server reads', async () => {
    const bodies: { attributes?: Record<string, unknown> }[] = [];
    server.use(
      admin(),
      emptySubscriptions(),
      http.post('*/api/v1/clusters/c1/subscriptions', async ({ request }) => {
        bodies.push((await request.json()) as { attributes?: Record<string, unknown> });
        return HttpResponse.json({
          dryRun: true,
          cap: 1000,
          overCap: false,
          partial: false,
          totalAffected: 0,
          nodes: [],
        });
      }),
    );
    const user = userEvent.setup();
    renderWithProviders(<Harness />);

    await user.type(await screen.findByRole('textbox', { name: /destination/i }), 'orders');
    await user.type(screen.getByRole('textbox', { name: /^name/i }), 'orders');
    await user.click(screen.getByRole('button', { name: 'Preview' }));

    await waitFor(() => expect(bodies).toHaveLength(1));
    expect(bodies[0].attributes).toMatchObject({ autoCreateAddress: true });
    expect(bodies[0].attributes).not.toHaveProperty('autoCreateDestination');
  });

  it('asks an ActiveMQ Classic cluster for a name only, and sends no destination or attributes', async () => {
    const bodies: Record<string, unknown>[] = [];
    server.use(
      admin(),
      emptySubscriptions(),
      http.get('*/api/v1/clusters/c1', () =>
        HttpResponse.json({
          id: 'c1',
          name: 'c1',
          system: { id: 'activemq', name: 'Apache ActiveMQ Classic' },
          kinds: [
            {
              id: 'activemq.queue',
              resourceClass: 'SUBSCRIPTION',
              partitioned: false,
              label: { singular: 'Queue', plural: 'Queues' },
              verbs: ['create'],
            },
          ],
          topology: { nodes: [] },
        }),
      ),
      http.post('*/api/v1/clusters/c1/subscriptions', async ({ request }) => {
        bodies.push((await request.json()) as Record<string, unknown>);
        return HttpResponse.json({
          dryRun: true,
          cap: 1000,
          overCap: false,
          partial: false,
          totalAffected: 0,
          nodes: [],
        });
      }),
    );
    const user = userEvent.setup();
    renderWithProviders(<Harness />);

    await user.type(await screen.findByRole('textbox', { name: /^name/i }), 'orders');
    expect(screen.queryByRole('textbox', { name: /destination/i })).not.toBeInTheDocument();
    expect(screen.queryByRole('radiogroup', { name: /routing type/i })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Preview' }));

    await waitFor(() => expect(bodies).toHaveLength(1));
    expect(bodies[0]).toEqual({ kind: 'activemq.queue', name: 'orders' });
  });

  it('closes and says where the request is when the create waits for approval', async () => {
    const held = vi.spyOn(notify, 'held');
    const onClose = vi.fn();
    server.use(
      admin(),
      emptySubscriptions(),
      http.post('*/api/v1/clusters/c1/subscriptions', () =>
        HttpResponse.json(
          { heldOperation: { summary: 'Create subscription orders', expiresAt: '', link: '' } },
          { status: 202, headers: { 'X-Rahdar-Held-Operation': 'h-1' } },
        ),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(<CreateSubscriptionForm clusterId="c1" opened onClose={onClose} />);

    await user.type(await screen.findByRole('textbox', { name: /destination/i }), 'orders');
    await user.type(screen.getByRole('textbox', { name: /^name/i }), 'orders');
    await user.click(screen.getByRole('button', { name: 'Create subscription' }));

    await waitFor(() => expect(held).toHaveBeenCalledWith(expect.objectContaining({ id: 'h-1' })));
    expect(onClose).toHaveBeenCalled();
  });

  describe('for a member of a team', () => {
    it('shows the patterns they may create under, and checks the name as it is typed', async () => {
      server.use(teamMember({ subscription: ['orders.#'], destination: ['orders.#'] }), emptySubscriptions());
      const user = userEvent.setup();
      renderWithProviders(<Harness />);

      const name = await screen.findByRole('textbox', { name: /^name/i });
      expect(await screen.findByText('You may create subscriptions under: orders.#.')).toBeInTheDocument();

      // No blur, no submit: the problem shows while the name is being typed.
      await user.type(name, 'billing.in');
      expect(
        await screen.findByText(/billing\.in is outside the patterns you may create subscriptions under/),
      ).toBeInTheDocument();

      await user.clear(name);
      await user.type(name, 'orders.in');
      await waitFor(() => expect(screen.queryByText(/is outside the patterns/)).not.toBeInTheDocument());
    });

    it('checks the destination against the destination patterns, which may differ from the subscription ones', async () => {
      server.use(teamMember({ subscription: ['orders.#'], destination: ['orders.addr.#'] }), emptySubscriptions());
      const user = userEvent.setup();
      renderWithProviders(<Harness />);

      const destination = await screen.findByRole('textbox', { name: /destination/i });
      expect(await screen.findByText(/You may create destinations under: orders\.addr\.#\./)).toBeInTheDocument();
      await user.type(destination, 'orders.in');

      expect(
        await screen.findByText(/orders\.in is outside the patterns you may create destinations under/),
      ).toBeInTheDocument();
    });

    it('does not restrict the name of someone whose grant reaches the cluster', async () => {
      server.use(admin(), emptySubscriptions());
      const user = userEvent.setup();
      renderWithProviders(<Harness />);

      await user.type(await screen.findByRole('textbox', { name: /^name/i }), 'anything.at.all');
      expect(screen.queryByText(/You may create subscriptions under/)).not.toBeInTheDocument();
      expect(screen.queryByText(/is outside the patterns/)).not.toBeInTheDocument();
    });
  });
});
