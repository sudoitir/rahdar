import { beforeEach, describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { paged } from '../../kernel/api/paging.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { LOADED_SYSTEMS } from '../../test/wire.ts';

describe('RegisterClusterPage', () => {
  beforeEach(() => {
    window.localStorage.clear();
    server.use(
      http.get('*/api/v1/auth/me', () =>
        HttpResponse.json({
          id: 'u1',
          username: 'operator',
          mustChangePassword: false,
          grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['*'] }],
        }),
      ),
      http.get('*/api/v1/clusters', () => HttpResponse.json(paged([]))),
      http.get('*/api/v1/environments', () => HttpResponse.json(paged([]))),
      http.get('*/api/v1/alerts/firing/counts', () => HttpResponse.json(paged([]))),
    );
  });

  it('is a page of its own, outside any cluster, whose address names the system', async () => {
    const { router } = renderAppAt('/clusters/new?system=kafka');

    expect(await screen.findByRole('heading', { name: 'Register a cluster', level: 1 })).toBeInTheDocument();
    expect(await screen.findByRole('textbox', { name: /Bootstrap servers/ })).toBeInTheDocument();
    expect(screen.queryByLabelText(/Broker management URL/)).not.toBeInTheDocument();
    expect(screen.getByRole('radio', { name: /Apache Kafka/ })).toBeChecked();
    expect(router.state.location.pathname).toBe('/clusters/new');
    // An estate page, under Clusters: the estate's sidebar says so, not a cluster's views.
    const estate = screen.getByRole('navigation', { name: 'Estate' });
    expect(within(estate).getByRole('link', { name: 'Clusters' })).toHaveAttribute('aria-current', 'page');
    expect(screen.queryByRole('navigation', { name: 'Cluster views' })).not.toBeInTheDocument();
    expect(within(estate).getByRole('link', { name: 'Clusters' })).toHaveAttribute('href', '/clusters');
  });

  it('shows the Artemis form for Artemis, with no bootstrap field', async () => {
    renderAppAt('/clusters/new?system=artemis');

    expect(await screen.findByLabelText(/Broker management URL/)).toBeInTheDocument();
    expect(screen.queryByRole('textbox', { name: /Bootstrap servers/ })).not.toBeInTheDocument();
  });

  it('shows the RabbitMQ form for RabbitMQ, with no bootstrap or Artemis field', async () => {
    renderAppAt('/clusters/new?system=rabbitmq');

    expect(await screen.findByRole('textbox', { name: /Management URLs/ })).toBeInTheDocument();
    expect(screen.queryByRole('textbox', { name: /Bootstrap servers/ })).not.toBeInTheDocument();
    expect(screen.queryByLabelText(/Broker management URL/)).not.toBeInTheDocument();
    expect(screen.getByRole('radio', { name: /RabbitMQ/ })).toBeChecked();
  });

  it('shows the node list for ActiveMQ Classic, with no bootstrap or Artemis field', async () => {
    renderAppAt('/clusters/new?system=activemq');

    expect(await screen.findByRole('textbox', { name: 'Node 1 OpenWire URL' })).toBeInTheDocument();
    expect(screen.queryByRole('textbox', { name: /Bootstrap servers/ })).not.toBeInTheDocument();
    expect(screen.queryByLabelText(/Broker management URL/)).not.toBeInTheDocument();
    expect(screen.getByRole('radio', { name: /Apache ActiveMQ Classic/ })).toBeChecked();
  });

  it('asks for a message store only once a second node is added, and names the topology', async () => {
    const user = userEvent.setup();
    renderAppAt('/clusters/new?system=activemq');
    await screen.findByRole('textbox', { name: 'Node 1 OpenWire URL' });
    expect(screen.queryByRole('combobox', { name: /message store/ })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Add a node' }));
    await user.type(screen.getByRole('textbox', { name: 'Node 1 name' }), 'a');
    await user.type(screen.getByRole('textbox', { name: 'Node 2 name' }), 'b');

    // Independent brokers by default: a network.
    expect(screen.getByRole('combobox', { name: 'Node 2 message store' })).toHaveValue('Its own store');
    expect(screen.getByText('Network of 2 brokers')).toBeInTheDocument();

    await user.click(screen.getByRole('combobox', { name: 'Node 2 message store' }));
    await user.click(await screen.findByRole('option', { name: 'Shared with a' }));
    expect(await screen.findByText('Shared-store pair')).toBeInTheDocument();
  });

  it('changes the form and the address when another system is chosen, by keyboard', async () => {
    const user = userEvent.setup();
    const { router } = renderAppAt('/clusters/new?system=artemis');
    await screen.findByLabelText(/Broker management URL/);

    await user.click(screen.getByRole('radio', { name: /Apache Kafka/ }));

    expect(await screen.findByRole('textbox', { name: /Bootstrap servers/ })).toBeInTheDocument();
    expect(router.state.location.search).toEqual({ system: 'kafka' });
  });

  it('fills the form from a link, says so, and leaves the password empty', async () => {
    const connection = {
      managementUrls: ['https://rabbit-1:15671'],
      credentials: { username: 'console', password: 'from-a-link' },
    };
    renderAppAt(
      `/clusters/new?system=rabbitmq&name=orders&connection=${encodeURIComponent(JSON.stringify(connection))}`,
    );

    expect(await screen.findByRole('textbox', { name: /Management URLs/ })).toHaveValue('https://rabbit-1:15671');
    expect(screen.getByRole('textbox', { name: 'Name' })).toHaveValue('orders');
    expect(screen.getByDisplayValue('console')).toBeInTheDocument();
    expect(screen.queryByDisplayValue('from-a-link')).not.toBeInTheDocument();
    expect(screen.getByText('Filled in by a link')).toBeInTheDocument();
    expect(within(screen.getByRole('list', { name: 'Hosts in the link' })).getByText('rabbit-1')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Register cluster' })).toBeDisabled();
  });

  it('says nothing about a link when the address names only the system', async () => {
    renderAppAt('/clusters/new?system=rabbitmq');
    await screen.findByRole('textbox', { name: /Management URLs/ });
    expect(screen.queryByText('Filled in by a link')).not.toBeInTheDocument();
  });

  it('asks to choose a system when the address names none and several are loaded', async () => {
    renderAppAt('/clusters/new');

    expect(await screen.findByText('Choose the system to see what its connection needs.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Check connection' })).not.toBeInTheDocument();
  });

  it('opens the only loaded system without a choice', async () => {
    server.use(http.get('*/api/v1/systems', () => HttpResponse.json(paged([LOADED_SYSTEMS[1]]))));
    renderAppAt('/clusters/new');

    expect(await screen.findByRole('textbox', { name: /Bootstrap servers/ })).toBeInTheDocument();
  });

  it('names the systems Rahdar supports when the address names one it does not load', async () => {
    renderAppAt('/clusters/new?system=pulsar');

    expect(await screen.findByText('That system is not loaded')).toBeInTheDocument();
    expect(screen.getByText(/Rahdar has no driver for "pulsar"/)).toHaveTextContent('Apache Kafka');
  });

  it('says why the systems could not be read, and retries', async () => {
    let failing = true;
    server.use(
      http.get('*/api/v1/systems', () =>
        failing
          ? HttpResponse.json({ title: 'Error', detail: 'The driver registry is down.' }, { status: 500 })
          : HttpResponse.json(paged(LOADED_SYSTEMS)),
      ),
    );
    const user = userEvent.setup();
    renderAppAt('/clusters/new?system=kafka');

    expect(await screen.findByText(/The driver registry is down/)).toBeInTheDocument();
    failing = false;
    // The view's own Retry, named exactly: the banner under the header has a "Retry now" of its own when offline.
    await user.click(screen.getByRole('button', { name: /^(Try again|Retry)$/ }));
    expect(await screen.findByRole('textbox', { name: /Bootstrap servers/ })).toBeInTheDocument();
  });

  it('is not mistaken for a cluster called "new"', async () => {
    renderAppAt('/clusters/new');
    await screen.findByRole('heading', { name: 'Register a cluster', level: 1 });
    expect(screen.queryByRole('button', { name: /Switch cluster/ })).not.toBeInTheDocument();
  });
});
