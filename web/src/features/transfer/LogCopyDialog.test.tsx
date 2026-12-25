import type { ComponentProps } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { ledger } from '../../test/features.ts';
import { Menu } from '@mantine/core';
import { act, screen, waitFor, within } from '@testing-library/react';
import { Notifications, notifications } from '@mantine/notifications';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';

import { useActionHost } from '../../kernel/actions/hostContext.ts';
import { paged } from '../../kernel/api/paging.ts';
import { holdButton } from '../../test/hold.ts';
import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { ARTEMIS_SYSTEM, KAFKA_KINDS, KAFKA_SYSTEM } from '../../test/wire.ts';
import type { LogPurpose, LogSelection } from './api.ts';
import { finding, logRun, meHandler, problem } from './fixtures.ts';

const navigate = vi.fn();

vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => navigate,
  useParams: () => ({ clusterId: 'c1' }),
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));

const { LogCopyDialog } = await import('./LogCopyDialog.tsx');
const { LogCopyDeadLetter, LogCopySelection } = await import('./LogCopyActions.tsx');

afterEach(() => {
  navigate.mockClear();
  act(() => notifications.clean());
});

const WHOLE: LogSelection = {
  ids: null,
  range: { partition: null, fromOffset: null, untilOffset: null, fromTime: null, untilTime: null },
  filter: null,
};

const summary = (id: string, name: string, system = KAFKA_SYSTEM) => ({
  id,
  name,
  nodeCount: 3,
  updatedAt: '2026-12-05T10:00:00Z',
  environmentId: null,
  system,
  kinds: KAFKA_KINDS,
});

const topic = (name: string, allowed = true) => ({
  nodeId: 'n1',
  nodeName: '1',
  id: `kafka.topic/${name}`,
  kind: 'kafka.topic',
  kindLabel: { singular: 'Topic', plural: 'Topics' },
  name,
  delivery: ['PUBLISH_SUBSCRIBE'],
  subscriptionCount: 0,
  messageCount: 0,
  allowedActions: allowed ? ['message:produce'] : [],
});

/** Two Kafka clusters and an Artemis one; the target cluster's topics are listed with what the caller may do. */
function mockWorld(permissions?: string[]) {
  const detail = (id: string, name: string) => ({
    ...summary(id, name),
    description: null,
    topology: { clusterId: id, nodes: [] },
    features: ledger({}, {}, 'kafka'),
    health: { level: 'OK', reasons: [] },
  });
  server.use(
    meHandler(permissions),
    http.get('*/api/v1/clusters/c1', () => HttpResponse.json(detail('c1', 'primary'))),
    http.get('*/api/v1/clusters/c2', () => HttpResponse.json(detail('c2', 'dr-site'))),
    http.get('*/api/v1/clusters', () =>
      HttpResponse.json(
        paged([summary('c1', 'primary'), summary('c2', 'dr-site'), summary('a1', 'legacy', ARTEMIS_SYSTEM)]),
      ),
    ),
    http.get('*/api/v1/clusters/c1/destinations', () =>
      HttpResponse.json(paged([topic('orders'), topic('orders-copy')])),
    ),
    http.get('*/api/v1/clusters/c2/destinations', () =>
      HttpResponse.json(paged([topic('orders-copy'), topic('audit-only', false)])),
    ),
  );
}

function open(purpose: LogPurpose = 'COPY', selection: LogSelection = WHOLE) {
  const onClose = vi.fn();
  renderWithProviders(
    <>
      <Notifications />
      <LogCopyDialog
        clusterId="c1"
        topicId="kafka.topic/orders"
        purpose={purpose}
        selection={selection}
        opened
        onClose={onClose}
      />
    </>,
  );
  return onClose;
}

const dialog = () => screen.findByRole('dialog', { name: /Copy records from orders/ });

async function chooseTarget(user: ReturnType<typeof userEvent.setup>, cluster = 'dr-site', topicName = 'orders-copy') {
  const d = await dialog();
  await user.click(within(d).getByLabelText('Target cluster'));
  await user.click(await screen.findByRole('option', { name: cluster }));
  await user.click(within(d).getByLabelText(/Target topic/));
  await user.click(await screen.findByRole('option', { name: topicName }));
}

describe('LogCopyDialog destination', () => {
  it('names what is copied, and asks for a target topic before it previews anything', async () => {
    mockWorld();
    let previews = 0;
    server.use(
      http.post('*/api/v1/clusters/c1/transfers/preview', () => {
        previews += 1;
        return HttpResponse.json(logRun({ state: 'PREVIEWED' }), { status: 201 });
      }),
    );
    const user = userEvent.setup();
    open();

    const d = await dialog();
    expect(within(d).getByText('From every record of orders.')).toBeInTheDocument();
    await user.click(within(d).getByRole('button', { name: 'Preview' }));

    expect(await within(d).findByText('Choose the topic the records go to.')).toBeInTheDocument();
    expect(previews).toBe(0);
  });

  it('summarises a selection by record', async () => {
    mockWorld();
    open('COPY', {
      ids: [
        { partition: 0, offset: 5 },
        { partition: 1, offset: 9 },
      ],
      range: null,
      filter: null,
    });

    expect(await screen.findByText('From the 2 selected records of orders.')).toBeInTheDocument();
  });

  it('lists a cluster of another system, and one the caller may not write to, disabled with the reason', async () => {
    mockWorld();
    const user = userEvent.setup();
    open();

    const d = await dialog();
    await user.click(within(d).getByLabelText('Target cluster'));
    const other = await screen.findByRole('option', { name: /legacy: a copy stays within one system/ });
    expect(other).toHaveAttribute('data-combobox-disabled', 'true');
  });

  it('lists a target topic the caller may not produce to, disabled', async () => {
    mockWorld();
    const user = userEvent.setup();
    open();

    const d = await dialog();
    await user.click(within(d).getByLabelText('Target cluster'));
    await user.click(await screen.findByRole('option', { name: 'dr-site' }));
    await user.click(within(d).getByLabelText(/Target topic/));

    expect(await screen.findByRole('option', { name: /audit-only: you may not produce to it/ })).toHaveAttribute(
      'data-combobox-disabled',
      'true',
    );
  });

  it('asks a re-drive for no target: each record goes back to its origin', async () => {
    mockWorld();
    open('REDRIVE');

    expect(
      await screen.findByText(/Each record goes back, on this cluster, to the topic its origin header names/),
    ).toBeInTheDocument();
    expect(screen.queryByLabelText(/Target topic/)).not.toBeInTheDocument();
  });

  it('lets a re-drive give up keeping partitions, which an origin with another partition count needs', async () => {
    mockWorld();
    const bodies: unknown[] = [];
    server.use(
      http.post('*/api/v1/clusters/c1/transfers/preview', async ({ request }) => {
        bodies.push(await request.json());
        return HttpResponse.json(
          logRun({
            purpose: 'REDRIVE',
            state: 'PREVIEWED',
            target: { clusterId: 'c1', clusterName: 'primary', topic: null },
            targets: [{ topic: 'kafka.topic/payments', count: 90, resolution: 'HEADER' }],
            estimate: 90,
          }),
          { status: 201 },
        );
      }),
    );
    const user = userEvent.setup();
    open('REDRIVE');
    const d = await screen.findByRole('dialog', { name: /Re-drive records from orders/ });
    const keep = within(d).getByRole('switch', { name: /Keep partitions/ });
    expect(keep).toBeChecked();
    await user.click(keep);
    await user.click(within(d).getByRole('button', { name: 'Preview' }));

    await within(d).findByText('90 records');
    expect(bodies[0]).toMatchObject({ purpose: 'REDRIVE', keepPartitions: false });
  });

  it('says why it cannot preview when the caller may not read the source', async () => {
    mockWorld(['message:produce']);
    const user = userEvent.setup();
    open();

    const d = await dialog();
    await user.click(within(d).getByRole('button', { name: 'Preview' }));

    expect(await within(d).findAllByText(/Browse messages/)).not.toHaveLength(0);
  });
});

describe('LogCopyDialog preview and confirmation', () => {
  it('previews, states the partition rule and the count, and starts only when the hold completes', async () => {
    mockWorld();
    const bodies: unknown[] = [];
    const executes: unknown[] = [];
    server.use(
      http.post('*/api/v1/clusters/c1/transfers/preview', async ({ request }) => {
        bodies.push(await request.json());
        return HttpResponse.json(
          logRun({
            state: 'PREVIEWED',
            findings: [
              finding(
                'WARN',
                'redrive-overlap',
                'Part of this span was re-driven before. Running it again sends those records a second time.',
              ),
            ],
          }),
          { status: 201 },
        );
      }),
      http.post('*/api/v1/clusters/c1/transfers/runs/r1/execute', async ({ request }) => {
        executes.push(await request.json());
        return HttpResponse.json(logRun({ state: 'RUNNING' }), { status: 202 });
      }),
    );
    const user = userEvent.setup();
    const onClose = open();
    await chooseTarget(user);
    const d = await dialog();
    await user.click(within(d).getByRole('button', { name: 'Preview' }));

    expect(
      await within(d).findByText(/Copy 1,000 records \(4.1 KB\) from orders on primary to orders-copy on dr-site/),
    ).toBeInTheDocument();
    expect(bodies[0]).toMatchObject({
      purpose: 'COPY',
      mode: 'COPY',
      source: 'kafka.topic/orders',
      targetClusterId: 'c2',
      targetTopic: 'kafka.topic/orders-copy',
      keepPartitions: true,
    });
    expect(within(d).getByText('Keeps partitions: both topics have 2.')).toBeInTheDocument();

    // A warning is acknowledged first; the hold names the count and a plain click does nothing.
    const hold = within(d).getByRole('button', { name: 'Copy 1,000 records' });
    expect(hold).toBeDisabled();
    await user.click(within(d).getByRole('checkbox', { name: /re-driven before/ }));
    expect(hold).toBeEnabled();
    await user.click(hold);
    expect(executes).toHaveLength(0);

    await holdButton(hold);

    await waitFor(() => expect(executes).toHaveLength(1));
    expect(executes[0]).toEqual({ planHash: 'hash-1', override: false, acknowledged: ['redrive-overlap'] });
    await waitFor(() => expect(navigate).toHaveBeenCalledWith({ to: '/clusters/c1/transfers/r1' }));
    expect(onClose).toHaveBeenCalled();
  });

  it('arms nothing when the target refuses, and says why', async () => {
    mockWorld();
    server.use(
      http.post('*/api/v1/clusters/c1/transfers/preview', () =>
        HttpResponse.json(
          logRun({
            state: 'PREVIEWED',
            findings: [finding('REFUSE', 'target-missing', 'The topic orders-copy does not exist on dr-site.')],
          }),
          { status: 201 },
        ),
      ),
    );
    const user = userEvent.setup();
    open();
    await chooseTarget(user);
    const d = await dialog();
    await user.click(within(d).getByRole('button', { name: 'Preview' }));

    expect(await within(d).findByText('The topic orders-copy does not exist on dr-site.')).toBeInTheDocument();
    expect(within(d).getByText(/nothing will run/)).toBeInTheDocument();
    expect(within(d).queryByRole('button', { name: /^Copy .* records$/ })).not.toBeInTheDocument();
  });

  it('shows a re-drive with the topics it resolves to and the records it will not send', async () => {
    mockWorld();
    server.use(
      http.post('*/api/v1/clusters/c1/transfers/preview', async ({ request }) => {
        expect(await request.json()).toMatchObject({ purpose: 'REDRIVE', targetTopic: null, targetClusterId: 'c1' });
        return HttpResponse.json(
          logRun({
            purpose: 'REDRIVE',
            state: 'PREVIEWED',
            target: { clusterId: 'c1', clusterName: 'primary', topic: null },
            targets: [{ topic: 'kafka.topic/payments', count: 90, resolution: 'HEADER' }],
            unresolved: 3,
            headersOnly: 5,
            estimate: 90,
          }),
          { status: 201 },
        );
      }),
    );
    const user = userEvent.setup();
    open('REDRIVE');
    const d = await screen.findByRole('dialog', { name: /Re-drive records from orders/ });
    await user.click(within(d).getByRole('button', { name: 'Preview' }));

    expect(await within(d).findByText('90 records')).toBeInTheDocument();
    expect(within(d).getByText('3 records')).toBeInTheDocument();
    expect(within(d).getByText(/their origin topic could not be resolved/i)).toBeInTheDocument();
    expect(within(d).getByText('5 records')).toBeInTheDocument();
    expect(within(d).getByText(/they do not hold the original record/i)).toBeInTheDocument();
    expect(within(d).getByRole('button', { name: 'Re-drive 90 records' })).toBeInTheDocument();
  });

  it('says which records go to the topic its name gives, and arms the run only once that warning is acknowledged', async () => {
    mockWorld();
    const executes: unknown[] = [];
    const warning =
      "40 records name no origin. They go to payments, read from this topic's name by the rule {origin}.dlq.";
    server.use(
      http.post('*/api/v1/clusters/c1/transfers/preview', () =>
        HttpResponse.json(
          logRun({
            purpose: 'REDRIVE',
            state: 'PREVIEWED',
            target: { clusterId: 'c1', clusterName: 'primary', topic: null },
            targets: [
              { topic: 'kafka.topic/payments', count: 90, resolution: 'HEADER' },
              { topic: 'kafka.topic/payments', count: 40, resolution: 'NAME' },
            ],
            findings: [finding('WARN', 'name-resolved-records', warning)],
            estimate: 130,
          }),
          { status: 201 },
        ),
      ),
      http.post('*/api/v1/clusters/c1/transfers/runs/r1/execute', async ({ request }) => {
        executes.push(await request.json());
        return HttpResponse.json(logRun({ state: 'RUNNING' }), { status: 202 });
      }),
    );
    const user = userEvent.setup();
    open('REDRIVE');
    const d = await screen.findByRole('dialog', { name: /Re-drive records from orders/ });
    expect(within(d).getByText(/An origin taken from the topic's name needs your acknowledgement/)).toBeInTheDocument();
    await user.click(within(d).getByRole('button', { name: 'Preview' }));

    // One topic, two bases: the basis is in each term, and the guessed one is marked in words.
    expect(await within(d).findByText("To payments · from the topic's name")).toBeInTheDocument();
    expect(within(d).getByText('To payments · from origin header')).toBeInTheDocument();
    expect(within(d).getByText('Guessed from the name')).toBeInTheDocument();
    expect(within(d).getByText('Sent only once you acknowledge the warning below')).toBeInTheDocument();
    expect(
      within(d).getByText(
        'Re-drive 130 records (4.1 KB) from orders back to the topics they came from, on primary. orders is unchanged; nothing is removed.',
      ),
    ).toBeInTheDocument();
    const hold = within(d).getByRole('button', { name: 'Re-drive 130 records' });
    expect(hold).toBeDisabled();
    expect(within(d).getByText(/Acknowledge the warning above to run this/)).toBeInTheDocument();

    await user.click(within(d).getByRole('checkbox', { name: warning }));
    expect(hold).toBeEnabled();
    await holdButton(hold);
    await waitFor(() =>
      expect(executes).toEqual([{ planHash: 'hash-1', override: false, acknowledged: ['name-resolved-records'] }]),
    );
  });

  it('does not call a cluster another cluster while the cluster list is still loading', async () => {
    mockWorld();
    server.use(
      http.get('*/api/v1/clusters', () => new Promise(() => {})),
      http.post('*/api/v1/clusters/c1/transfers/preview', () =>
        HttpResponse.json(
          logRun({
            purpose: 'REDRIVE',
            state: 'PREVIEWED',
            target: { clusterId: 'c1', clusterName: 'primary', topic: null },
            estimate: 90,
          }),
          { status: 201 },
        ),
      ),
    );
    const user = userEvent.setup();
    open('REDRIVE');
    const d = await screen.findByRole('dialog', { name: /Re-drive records from orders/ });
    await user.click(within(d).getByRole('button', { name: 'Preview' }));

    expect(await within(d).findByText(/back to the topics they came from, on the cluster\./)).toBeInTheDocument();
    expect(within(d).queryByText(/another cluster/)).not.toBeInTheDocument();
  });

  it('says a run held by the approval gate waits, and links to its request', async () => {
    mockWorld();
    const heldId = '5e6f1c2e-0000-4000-8000-000000000001';
    server.use(
      http.post('*/api/v1/clusters/c1/transfers/preview', () =>
        HttpResponse.json(logRun({ state: 'PREVIEWED' }), { status: 201 }),
      ),
      http.post('*/api/v1/clusters/c1/transfers/runs/r1/execute', () =>
        HttpResponse.json(
          {
            outcome: 'held',
            heldOperation: {
              id: heldId,
              summary: 'Copy 1,000 records from orders on primary to orders-copy on dr-site',
            },
          },
          { status: 202, headers: { 'X-Rahdar-Held-Operation': heldId } },
        ),
      ),
    );
    const user = userEvent.setup();
    const onClose = open();
    await chooseTarget(user);
    const d = await dialog();
    await user.click(within(d).getByRole('button', { name: 'Preview' }));
    await holdButton(await within(d).findByRole('button', { name: 'Copy 1,000 records' }));

    expect(await within(d).findByText('Sent for approval')).toBeInTheDocument();
    expect(within(d).getByRole('link', { name: 'View request' })).toHaveAttribute('href', `/operations/${heldId}`);
    expect(within(d).getByText(/Nothing has been copied yet/)).toBeInTheDocument();
    expect(navigate).not.toHaveBeenCalled();
    expect(onClose).not.toHaveBeenCalled();
  });

  it('offers a new preview when the plan went stale', async () => {
    mockWorld();
    server.use(
      http.post('*/api/v1/clusters/c1/transfers/preview', () =>
        HttpResponse.json(logRun({ state: 'PREVIEWED' }), { status: 201 }),
      ),
      http.post('*/api/v1/clusters/c1/transfers/runs/r1/execute', () =>
        problem(409, 'stale-preview', 'The preview is out of date', 'The topic changed since the preview.'),
      ),
    );
    const user = userEvent.setup();
    open();
    await chooseTarget(user);
    const d = await dialog();
    await user.click(within(d).getByRole('button', { name: 'Preview' }));
    await holdButton(await within(d).findByRole('button', { name: 'Copy 1,000 records' }));

    expect(await within(d).findByText(/Nothing was copied\. Preview again/)).toBeInTheDocument();
    expect(within(d).getByRole('button', { name: 'Preview again' })).toBeInTheDocument();
  });
});

/** The contribution as the messages screen renders it, with the host of the menu it is in. */
const Selection = (props: Omit<ComponentProps<typeof LogCopySelection>, 'host'>) => (
  <LogCopySelection {...props} host={useActionHost()} />
);

describe('the entry points', () => {
  it('copies the picked records of a topic from "Copy to topic…"', async () => {
    mockWorld();
    server.use(http.get('*/api/v1/clusters/c1/subscriptions', () => HttpResponse.json(paged([]))));
    const user = userEvent.setup();
    renderWithProviders(
      <Menu defaultOpened>
        <Menu.Target>
          <button type="button">Actions</button>
        </Menu.Target>
        <Menu.Dropdown>
          <Selection
            clusterId="c1"
            subscription={{ id: 'kafka.topic/orders', kind: 'kafka.topic', name: 'orders' }}
            selection={{ kind: 'all' }}
            records={[
              { partition: 0, offset: 5 },
              { partition: 1, offset: 9 },
            ]}
            total={2}
            clear={() => {}}
          />
        </Menu.Dropdown>
      </Menu>,
    );

    await user.click(await screen.findByRole('menuitem', { name: 'Copy to topic…' }));

    expect(await screen.findByText('From the 2 selected records of orders.')).toBeInTheDocument();
  });

  it('re-drives or copies a dead-letter topic from its row', async () => {
    mockWorld();
    const user = userEvent.setup();
    renderWithProviders(
      <LogCopyDeadLetter
        clusterId="c1"
        destination={{
          id: 'kafka.topic/orders.dlt',
          kind: 'kafka.topic',
          kindLabel: { singular: 'Topic', plural: 'Topics' },
          name: 'orders.dlt',
          purpose: 'dead-letter',
          subscriptions: [],
          source: 'broker',
          origins: ['kafka.topic/orders'],
          depth: 12,
          redrivenThrough: [],
          mappingId: null,
        }}
      />,
    );

    await user.click(await screen.findByRole('button', { name: 'Re-drive orders.dlt' }));

    expect(await screen.findByRole('dialog', { name: 'Re-drive records from orders.dlt' })).toBeInTheDocument();
    expect(screen.getByText('Only records not yet re-driven.')).toBeInTheDocument();
  });

  it('copies the whole dead-letter topic from its row, and closes the dialog without starting anything', async () => {
    mockWorld();
    const user = userEvent.setup();
    renderWithProviders(
      <LogCopyDeadLetter
        clusterId="c1"
        destination={{
          id: 'kafka.topic/orders.dlt',
          kind: 'kafka.topic',
          kindLabel: { singular: 'Topic', plural: 'Topics' },
          name: 'orders.dlt',
          purpose: 'dead-letter',
          subscriptions: [],
          source: 'broker',
          origins: [],
          depth: null,
          redrivenThrough: [],
          mappingId: null,
        }}
      />,
    );

    await user.click(await screen.findByRole('button', { name: 'Copy orders.dlt to a topic' }));
    const d = await screen.findByRole('dialog', { name: 'Copy records from orders.dlt to a topic' });
    expect(within(d).getByLabelText('Target cluster')).toBeInTheDocument();

    await user.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  });

  it('blocks both buttons on a dead-letter row, with the reason, for someone who may not browse messages', async () => {
    mockWorld(['cluster:read']);
    renderWithProviders(
      <LogCopyDeadLetter
        clusterId="c1"
        destination={{
          id: 'kafka.topic/orders.dlt',
          kind: 'kafka.topic',
          kindLabel: { singular: 'Topic', plural: 'Topics' },
          name: 'orders.dlt',
          purpose: 'dead-letter',
          subscriptions: [],
          source: 'broker',
          origins: [],
          depth: 3,
          redrivenThrough: [],
          mappingId: null,
        }}
      />,
    );

    await waitFor(() => expect(screen.getByRole('button', { name: 'Copy orders.dlt to a topic' })).toBeDisabled());
    expect(screen.getByRole('button', { name: 'Re-drive orders.dlt' })).toBeDisabled();
  });
});
