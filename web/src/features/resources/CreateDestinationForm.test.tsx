import { useState } from 'react';
import { describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { ARTEMIS_KINDS, ARTEMIS_SYSTEM } from '../../test/wire.ts';
import { CreateDestinationForm } from './CreateDestinationForm.tsx';

const CLASSIC_KINDS = [
  {
    id: 'activemq.queue',
    resourceClass: 'SUBSCRIPTION',
    partitioned: false,
    label: { singular: 'Queue', plural: 'Queues' },
    verbs: ['create'],
  },
  {
    id: 'activemq.topic',
    resourceClass: 'DESTINATION',
    partitioned: false,
    label: { singular: 'Topic', plural: 'Topics' },
    verbs: ['create'],
  },
];

function cluster(system: object, kinds: object[]) {
  return http.get('*/api/v1/clusters/c1', () =>
    HttpResponse.json({ id: 'c1', name: 'c1', system, kinds, topology: { nodes: [] } }),
  );
}

function outcome(dryRun: boolean) {
  return {
    dryRun,
    cap: 1000,
    overCap: false,
    partial: false,
    totalAffected: 0,
    identityBasis: 'INCARNATION',
    nodes: [
      {
        nodeId: 'a',
        nodeName: 'node-a',
        status: dryRun ? 'WOULD_APPLY' : 'APPLIED',
        affected: null,
        error: null,
      },
    ],
  };
}

function Harness({ routing, onClose = () => {} }: Readonly<{ routing: boolean; onClose?: () => void }>) {
  return <CreateDestinationForm clusterId="c1" opened onClose={onClose} routing={routing} />;
}

describe('CreateDestinationForm', () => {
  it('previews and then creates an Artemis address with the chosen routing types', async () => {
    const bodies: unknown[] = [];
    server.use(
      cluster(ARTEMIS_SYSTEM, ARTEMIS_KINDS),
      http.post('*/api/v1/clusters/c1/destinations', async ({ request }) => {
        const dryRun = new URL(request.url).searchParams.get('dryRun') === 'true';
        bodies.push({ dryRun, body: await request.json() });
        return HttpResponse.json(outcome(dryRun));
      }),
    );
    const user = userEvent.setup();
    renderWithProviders(<Harness routing />);

    expect(await screen.findByRole('dialog', { name: 'Create a destination' })).toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole('textbox', { name: 'Name' })).toHaveFocus());
    expect(screen.getByRole('checkbox', { name: /Anycast/ })).toBeChecked();
    await user.type(screen.getByRole('textbox', { name: 'Name' }), 'orders.created');
    await user.click(screen.getByRole('checkbox', { name: /Multicast/ }));
    await user.click(screen.getByRole('button', { name: 'Preview the destination' }));

    expect(await screen.findByRole('dialog', { name: 'Create destination orders.created' })).toBeInTheDocument();
    expect(screen.getByText('Nothing has been created yet.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Create the destination' }));

    expect(await screen.findByRole('group', { name: 'Result' })).toBeInTheDocument();
    expect(bodies).toEqual([
      {
        dryRun: true,
        body: { kind: 'artemis.address', name: 'orders.created', attributes: { routingTypes: 'ANYCAST,MULTICAST' } },
      },
      {
        dryRun: false,
        body: { kind: 'artemis.address', name: 'orders.created', attributes: { routingTypes: 'ANYCAST,MULTICAST' } },
      },
    ]);
  });

  it('asks a Classic cluster for a name only, and says the topic is created durable', async () => {
    const bodies: unknown[] = [];
    server.use(
      cluster({ id: 'activemq', name: 'Apache ActiveMQ Classic' }, CLASSIC_KINDS),
      http.post('*/api/v1/clusters/c1/destinations', async ({ request }) => {
        bodies.push(await request.json());
        return HttpResponse.json(outcome(true));
      }),
    );
    const user = userEvent.setup();
    renderWithProviders(<Harness routing={false} />);

    expect(await screen.findByRole('dialog', { name: 'Create a topic' })).toBeInTheDocument();
    expect(screen.queryByRole('checkbox')).not.toBeInTheDocument();
    expect(screen.getByText('Classic creates the topic durable.')).toBeInTheDocument();
    await user.type(await screen.findByRole('textbox', { name: 'Name' }), 'prices');
    await user.click(screen.getByRole('button', { name: 'Preview the topic' }));

    expect(await screen.findByRole('dialog', { name: 'Create topic prices' })).toBeInTheDocument();
    expect(bodies).toEqual([{ kind: 'activemq.topic', name: 'prices', attributes: {} }]);
  });

  it('validates the name and the routing types before any request, and focuses the first invalid field', async () => {
    server.use(cluster(ARTEMIS_SYSTEM, ARTEMIS_KINDS));
    const user = userEvent.setup();
    renderWithProviders(<Harness routing />);

    await user.click(await screen.findByRole('button', { name: 'Preview the destination' }));
    expect(await screen.findByText('Enter the name of the destination.')).toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole('textbox', { name: 'Name' })).toHaveFocus());

    await user.type(screen.getByRole('textbox', { name: 'Name' }), 'two words');
    await user.click(screen.getByRole('checkbox', { name: /Anycast/ }));
    await user.click(screen.getByRole('button', { name: 'Preview the destination' }));
    expect(await screen.findByText('A name has no spaces.')).toBeInTheDocument();
    expect(screen.getByText('Choose at least one routing type.')).toBeInTheDocument();
  });

  it("shows the broker's refusal in the dialog, and Back returns to the form with the values kept", async () => {
    server.use(
      cluster(ARTEMIS_SYSTEM, ARTEMIS_KINDS),
      http.post('*/api/v1/clusters/c1/destinations', ({ request }) =>
        new URL(request.url).searchParams.get('dryRun') === 'true'
          ? HttpResponse.json(outcome(true))
          : HttpResponse.json(
              { type: 'about:blank', title: 'Broker refused', status: 409, detail: 'The address already exists.' },
              { status: 409, headers: { 'Content-Type': 'application/problem+json' } },
            ),
      ),
    );
    const user = userEvent.setup();
    renderWithProviders(<Harness routing />);

    await user.type(await screen.findByRole('textbox', { name: 'Name' }), 'orders');
    await user.click(screen.getByRole('button', { name: 'Preview the destination' }));
    await user.click(await screen.findByRole('button', { name: 'Create the destination' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('The address already exists.');

    await user.click(screen.getByRole('button', { name: 'Back' }));
    expect(await screen.findByRole('textbox', { name: 'Name' })).toHaveValue('orders');
  });

  it('closes on Escape and gives focus back to the button that opened it', async () => {
    server.use(cluster(ARTEMIS_SYSTEM, ARTEMIS_KINDS));
    const user = userEvent.setup();
    function Opener() {
      const [open, setOpen] = useState(false);
      return (
        <>
          <button onClick={() => setOpen(true)}>New destination</button>
          <CreateDestinationForm clusterId="c1" opened={open} onClose={() => setOpen(false)} routing />
        </>
      );
    }
    renderWithProviders(<Opener />);

    const opener = screen.getByRole('button', { name: 'New destination' });
    await user.click(opener);
    await waitFor(() => expect(screen.getByRole('textbox', { name: 'Name' })).toHaveFocus());
    await user.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(opener).toHaveFocus();
  });
});
