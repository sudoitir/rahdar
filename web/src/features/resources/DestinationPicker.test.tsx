import { destinationId, destinationIdentity, subscriptionIdentity } from '../../test/wire.ts';
import { useState } from 'react';
import { Modal } from '@mantine/core';
import { describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { DestinationPicker } from './DestinationPicker.tsx';

function subscription(over: Record<string, unknown> = {}) {
  return {
    ...subscriptionIdentity('orders.request', 'orders.request'),
    durable: true,
    backlog: { value: 12, accuracy: 'EXACT', reason: null, breakdown: false },
    totalConsumerCount: 1,
    totalDeliveringCount: 0,
    totalScheduledCount: 0,
    nodesPresent: 3,
    nodesTotal: 3,
    perNode: [],
    ...over,
  };
}

function page(rows: ReturnType<typeof subscription>[]) {
  return { data: rows, count: rows.length, page: 1, pageSize: 300 };
}

function Harness({ initial = '' }: { initial?: string }) {
  return <DestinationPicker clusterId="c1" value={initial} onChange={() => {}} label="Request destination" />;
}

describe('DestinationPicker', () => {
  it('suggests the broker’s destinations with their type and depth', async () => {
    server.use(
      http.get('*/api/v1/clusters/c1/subscriptions', () =>
        HttpResponse.json(
          page([
            subscription(),
            subscription({
              destination: destinationId('orders.events'),
              nativeAttributes: { routingType: 'MULTICAST' },
            }),
          ]),
        ),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(<Harness />);

    await user.click(screen.getByRole('textbox', { name: /request destination/i }));

    // The whole row is one accessible name, so a screen reader announces the
    // destination with the two facts that distinguish a request subscription from a reply one.
    expect(
      await screen.findByRole('option', { name: 'orders.request, anycast, 12 messages, on 3 of 3 nodes' }),
    ).toBeInTheDocument();
    expect(screen.getByRole('option', { name: /^orders\.events, multicast,/ })).toBeInTheDocument();
  });

  it('shows an destination in full rather than truncating it to fit the field', async () => {
    // The option used to lay the destination and its meta out as two columns inside a
    // 240px dropdown, so `flex: none` meta won and every long destination rendered as
    // an ellipsis — useless for exactly the names this picker exists to tell apart.
    const long = 'orders.reply.responder-with-a-rather-long-node-name.v1';
    server.use(
      http.get('*/api/v1/clusters/c1/subscriptions', () =>
        HttpResponse.json(page([subscription({ destination: destinationId(long) })])),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(<Harness />);

    await user.click(screen.getByRole('textbox', { name: /request destination/i }));

    // The name is on one line, cut with an ellipsis by the style; its full text is in the option's name and in the
    // tooltip that opens after a pause when it is cut.
    const option = await screen.findByRole('option', { name: new RegExp(`^${long},`) });
    expect(option).toHaveTextContent(long);
  });

  it('filters the suggestions by routing type', async () => {
    server.use(
      http.get('*/api/v1/clusters/c1/subscriptions', () =>
        HttpResponse.json(
          page([
            subscription(),
            subscription({
              destination: destinationId('orders.events'),
              nativeAttributes: { routingType: 'MULTICAST' },
            }),
          ]),
        ),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(<Harness />);

    await user.click(screen.getByRole('textbox', { name: /request destination/i }));
    await screen.findByRole('option', { name: /orders\.events/ });

    await user.click(screen.getByRole('checkbox', { name: 'multicast' }));

    await waitFor(() => expect(screen.queryByRole('option', { name: /orders\.request/ })).not.toBeInTheDocument());
    expect(screen.getByRole('option', { name: /orders\.events/ })).toBeInTheDocument();
  });

  it('says nothing about a prefilled name until the field is left, then says so without blocking it', async () => {
    server.use(http.get('*/api/v1/clusters/c1/subscriptions', () => HttpResponse.json(page([]))));
    const user = userEvent.setup();
    renderWithProviders(
      <DestinationPicker
        clusterId="c1"
        value="not.a.real.destination"
        onChange={() => {}}
        label="Request destination"
        unknownHint="No destination on this cluster has that name yet."
      />,
    );

    await waitFor(() =>
      expect(screen.getByRole('textbox', { name: /request destination/i })).toHaveValue('not.a.real.destination'),
    );
    expect(screen.queryByText('No destination on this cluster has that name yet.')).not.toBeInTheDocument();

    await user.click(screen.getByRole('textbox', { name: /request destination/i }));
    await user.tab();
    await user.tab();

    expect(await screen.findByText('No destination on this cluster has that name yet.')).toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: /request destination/i })).toHaveValue('not.a.real.destination');
  });

  it('stays usable when the subscription list cannot be read', async () => {
    server.use(
      http.get('*/api/v1/clusters/c1/subscriptions', () =>
        HttpResponse.json(
          { title: 'Unexpected broker response', detail: 'The broker is unreachable.' },
          { status: 502 },
        ),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(<Harness />);

    await user.click(screen.getByRole('textbox', { name: /request destination/i }));

    expect(await screen.findByText(/type an destination by hand/i)).toBeInTheDocument();
  });

  describe('offering only the destinations the caller holds a permission on', () => {
    function destination(name: string, allowedActions: string[]) {
      return {
        nodeId: 'n1',
        nodeName: 'node-a',
        ...destinationIdentity(name),
        routingTypes: 'ANYCAST',
        subscriptionCount: 1,
        messageCount: 0,
        allowedActions,
      };
    }

    function serveDestinations() {
      server.use(
        http.get('*/api/v1/clusters/c1/subscriptions', () =>
          HttpResponse.json(
            page([
              subscription({ destination: destinationId('orders.in') }),
              subscription({ destination: destinationId('billing.in') }),
            ]),
          ),
        ),
        http.get('*/api/v1/clusters/c1/destinations', () =>
          HttpResponse.json({
            data: [destination('orders.in', ['message:send']), destination('billing.in', ['destination:read'])],
            count: 2,
            page: 1,
            pageSize: 300,
          }),
        ),
      );
    }

    it('lists the destinations that allow it, and leaves out the ones that do not', async () => {
      serveDestinations();
      const user = userEvent.setup();
      renderWithProviders(
        <DestinationPicker clusterId="c1" value="" onChange={() => {}} label="Target" permission="message:send" />,
      );

      await user.click(screen.getByRole('textbox', { name: /target/i }));

      expect(await screen.findByRole('option', { name: /^orders\.in,/ })).toBeInTheDocument();
      await waitFor(() => expect(screen.queryByRole('option', { name: /^billing\.in,/ })).not.toBeInTheDocument());
    });

    it('says so when the typed name is an destination the caller may not use', async () => {
      serveDestinations();
      renderWithProviders(
        <DestinationPicker
          clusterId="c1"
          value="billing.in"
          onChange={() => {}}
          label="Target"
          permission="message:send"
        />,
      );

      expect(
        await screen.findByText('You do not hold message:send on the destination billing.in.'),
      ).toBeInTheDocument();
    });

    it('offers every destination when no permission is asked for', async () => {
      serveDestinations();
      const user = userEvent.setup();
      renderWithProviders(<DestinationPicker clusterId="c1" value="" onChange={() => {}} label="Target" />);

      await user.click(screen.getByRole('textbox', { name: /target/i }));

      expect(await screen.findByRole('option', { name: /^billing\.in,/ })).toBeInTheDocument();
      expect(screen.getByRole('option', { name: /^orders\.in,/ })).toBeInTheDocument();
    });
  });
});

describe('DestinationPicker choosing a subscription', () => {
  const archive = () =>
    subscription({
      ...subscriptionIdentity('ARCHIVE-Q', 'archive.address'),
      allowedActions: ['message:send'],
      nativeAttributes: { routingType: 'ANYCAST' },
    });

  function serve(rows: ReturnType<typeof subscription>[]) {
    server.use(http.get('*/api/v1/clusters/c1/subscriptions', () => HttpResponse.json(page(rows))));
  }

  function Pick({
    onPick = () => {},
    permission,
    exclude,
  }: {
    onPick?: (row: unknown) => void;
    permission?: string;
    exclude?: string;
  }) {
    const [value, setValue] = useState('');
    return (
      <DestinationPicker
        clusterId="c1"
        pick="subscription"
        value={value}
        onChange={setValue}
        onPick={onPick}
        permission={permission}
        exclude={exclude}
        label="Target subscription"
      />
    );
  }

  it('never offers the subscription a move starts from as its own target', async () => {
    const source = archive();
    serve([source, subscription()]);
    const user = userEvent.setup();
    renderWithProviders(<Pick exclude={source.id} />);

    await user.click(screen.getByRole('textbox', { name: 'Target subscription' }));

    expect(await screen.findByRole('option', { name: /^orders\.request, / })).toBeInTheDocument();
    expect(screen.queryByRole('option', { name: /^ARCHIVE-Q, / })).toBeNull();
  });

  it('offers a subscription by its own name and reports the row it was picked from', async () => {
    serve([archive()]);
    const picked: unknown[] = [];
    const user = userEvent.setup();
    renderWithProviders(<Pick onPick={(row) => picked.push(row)} />);

    await user.click(screen.getByRole('textbox', { name: 'Target subscription' }));
    await user.click(
      await screen.findByRole('option', { name: 'ARCHIVE-Q, archive.address, anycast, 12 messages, on 3 of 3 nodes' }),
    );

    expect(screen.getByRole('textbox', { name: 'Target subscription' })).toHaveValue('ARCHIVE-Q');
    expect(picked.at(-1)).toMatchObject({ name: 'ARCHIVE-Q', id: expect.stringContaining('ARCHIVE-Q') });

    await user.type(screen.getByRole('textbox', { name: 'Target subscription' }), 'x');
    expect(picked.at(-1)).toBeNull();
  });

  it('names a subscription that has no destination by its own name, without a destination part', async () => {
    serve([subscription({ ...subscriptionIdentity('ORDERS', ''), destination: null })]);
    const user = userEvent.setup();
    renderWithProviders(<Pick />);

    await user.click(screen.getByRole('textbox', { name: 'Target subscription' }));

    expect(await screen.findByRole('option', { name: /^ORDERS, / })).toBeInTheDocument();
  });

  it('offers the routing types only when a loaded row has one', async () => {
    serve([subscription({ ...subscriptionIdentity('ORDERS', 'ORDERS'), nativeAttributes: {} })]);
    const user = userEvent.setup();
    renderWithProviders(<Pick />);

    await user.click(screen.getByRole('textbox', { name: 'Target subscription' }));
    await screen.findByRole('option', { name: /^ORDERS/ });

    expect(screen.queryByRole('group', { name: 'Routing type' })).not.toBeInTheDocument();
  });

  it('says there is no subscription yet, with the next step, on an empty cluster', async () => {
    serve([]);
    const user = userEvent.setup();
    renderWithProviders(<Pick />);

    await user.click(screen.getByRole('textbox', { name: 'Target subscription' }));

    expect(await screen.findByText('This cluster has no subscription yet.')).toBeInTheDocument();
  });

  function serveSendOn(destination: string, allowedActions: string[]) {
    server.use(
      http.get('*/api/v1/clusters/c1/destinations', () =>
        HttpResponse.json({
          data: [
            {
              nodeId: 'n1',
              nodeName: 'node-a',
              ...destinationIdentity(destination),
              routingTypes: 'ANYCAST',
              subscriptionCount: 1,
              messageCount: 0,
              allowedActions,
            },
          ],
          count: 1,
          page: 1,
          pageSize: 300,
        }),
      ),
    );
  }

  it('offers a subscription whose destination the caller may send to, though its own row never lists sending', async () => {
    serve([subscription({ ...subscriptionIdentity('ORDERS', 'orders.in'), allowedActions: ['subscription:read'] })]);
    serveSendOn('orders.in', ['message:send']);
    const user = userEvent.setup();
    renderWithProviders(<Pick permission="message:send" />);

    await user.click(screen.getByRole('textbox', { name: 'Target subscription' }));

    expect(await screen.findByRole('option', { name: /^ORDERS, orders\.in/ })).toBeInTheDocument();
  });

  it('offers a subscription with no destination, which the server checks when the messages are sent', async () => {
    serve([subscription({ ...subscriptionIdentity('ORDERS', ''), destination: null, allowedActions: [] })]);
    serveSendOn('other', []);
    const user = userEvent.setup();
    renderWithProviders(<Pick permission="message:send" />);

    await user.click(screen.getByRole('textbox', { name: 'Target subscription' }));

    expect(await screen.findByRole('option', { name: /^ORDERS, / })).toBeInTheDocument();
  });

  it('says none of the subscriptions lets the caller send when permission hides them all', async () => {
    serve([subscription({ ...subscriptionIdentity('ORDERS', 'ORDERS'), allowedActions: ['subscription:read'] })]);
    serveSendOn('ORDERS', ['destination:read']);
    const user = userEvent.setup();
    renderWithProviders(<Pick permission="message:send" />);

    await user.click(screen.getByRole('textbox', { name: 'Target subscription' }));

    expect(
      await screen.findByText(
        'None of the 1 subscriptions here lets you send: sending needs message:send on the target.',
      ),
    ).toBeInTheDocument();
  });

  it('says no subscription has the chosen routing type, and clears it from the notice', async () => {
    serve([archive()]);
    const user = userEvent.setup();
    renderWithProviders(<Pick />);

    await user.click(screen.getByRole('textbox', { name: 'Target subscription' }));
    await screen.findByRole('option', { name: /^ARCHIVE-Q/ });
    await user.click(screen.getByRole('checkbox', { name: 'multicast' }));

    expect(await screen.findByText(/No subscription with routing type multicast matches\./)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Clear the routing type' }));
    expect(await screen.findByRole('option', { name: /^ARCHIVE-Q/ })).toBeInTheDocument();
  });

  it('closes the dropdown on the first Escape and leaves the dialog open', async () => {
    serve([archive()]);
    const closed = vi.fn();
    const user = userEvent.setup();
    renderWithProviders(
      <Modal opened onClose={closed} title="Move">
        <Pick />
      </Modal>,
    );

    await user.click(screen.getByRole('textbox', { name: 'Target subscription' }));
    await screen.findByRole('option', { name: /^ARCHIVE-Q/ });
    await user.keyboard('{Escape}');

    await waitFor(() => expect(screen.queryByRole('option', { name: /^ARCHIVE-Q/ })).not.toBeInTheDocument());
    expect(closed).not.toHaveBeenCalled();
    await user.keyboard('{Escape}');
    expect(closed).toHaveBeenCalledTimes(1);
  });
});
