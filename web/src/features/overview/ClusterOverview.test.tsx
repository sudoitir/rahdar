import { describe, expect, it, onTestFinished } from 'vitest';
import { delay, http, HttpResponse } from 'msw';
import { focusManager } from '@tanstack/react-query';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { ledger } from '../../test/features.ts';
import { ARTEMIS_KINDS, ARTEMIS_SYSTEM, KAFKA_SYSTEM, RABBITMQ_SYSTEM } from '../../test/wire.ts';
import type { NodePair } from '../../kernel/lanes/api.ts';
import type { ClusterOverviewView } from './api.ts';
import { CLUSTER, figure, overviewOf, queue, shellWith, type Lists } from './fixtures.ts';

const ADDRESS = `/clusters/${CLUSTER}`;

async function open(overview: ClusterOverviewView = overviewOf(), lists: Lists = {}) {
  shellWith(() => overview, overview.system, lists);
  const app = renderAppAt(ADDRESS);
  await screen.findByRole('region', { name: /^(Largest backlogs|Also waiting)$/ });
  return app;
}

const missing = () => screen.getByRole('list', { name: 'What is not shown' });
const figureOf = (label: string) => screen.getByText(label, { selector: 'dt' }).closest('div') as HTMLElement;

describe('ClusterOverview', () => {
  it('reads the page in the order an operator asks: is it well, how much moves, what waits, what happened', async () => {
    await open();

    expect(screen.getByText('prod is healthy.')).toBeInTheDocument();
    expect(screen.getByText(/^2 of 2 nodes answer, read at /)).toBeInTheDocument();
    expect(screen.getAllByRole('heading').map((h) => [h.tagName, h.textContent])).toEqual([
      ['H1', 'Overview'],
      ['H2', 'Largest backlogs'],
      ['H2', 'Messages a second'],
      ['H2', 'What happened'],
    ]);
    // The seven figures and the system's own, each once; a zero that says nothing is wrong is left out.
    expect(screen.getByText('12,400')).toBeInTheDocument();
    expect(screen.getByText('182.5')).toBeInTheDocument();
    expect(screen.getByText('180')).toBeInTheDocument();
    expect(figureOf('in flight')).toHaveTextContent('3in flight');
    expect(figureOf('consumers')).toHaveTextContent('42consumers');
    expect(figureOf('addresses')).toHaveTextContent('14addresses');
    expect(screen.queryByText('dead letters')).not.toBeInTheDocument();
    expect(screen.queryByRole('list', { name: 'What is not shown' })).not.toBeInTheDocument();
  });

  it('is what the cluster address opens, with its entry the open one in the sidebar', async () => {
    await open();

    const nav = screen.getByRole('navigation', { name: 'Cluster views' });
    const overview = await within(nav).findByRole('link', { name: 'Overview' });
    expect(overview).toHaveAttribute('aria-current', 'page');
    expect(within(nav).getByRole('link', { name: 'Topology' })).not.toHaveAttribute('aria-current');
  });

  it("never shows one cluster's Overview under another cluster's address while the other loads", async () => {
    shellWith(() => overviewOf());
    server.use(
      http.get('*/api/v1/clusters/c2', () =>
        HttpResponse.json({
          id: 'c2',
          name: 'edge',
          description: null,
          system: ARTEMIS_SYSTEM,
          kinds: ARTEMIS_KINDS,
          topology: { clusterId: 'c2', nodes: [], unmanaged: [] },
          health: { clusterId: 'c2', level: 'OK', splitBrain: 'NONE', replicationBehind: false, notes: [] },
          features: ledger(),
        }),
      ),
      http.get('*/api/v1/clusters/c2/overview', async () => {
        await delay('infinite');
        return HttpResponse.json({});
      }),
    );
    const { router } = renderAppAt(ADDRESS);
    await screen.findByText('prod is healthy.');

    await act(() => router.navigate({ to: '/clusters/c2' }));

    await waitFor(() => expect(router.state.location.pathname).toBe('/clusters/c2'));
    expect(screen.queryByText('prod is healthy.')).not.toBeInTheDocument();
    expect(screen.queryByText('12,400')).not.toBeInTheDocument();
  });

  it('opens on g g from another view of the cluster', async () => {
    shellWith(() => overviewOf());
    const { router } = renderAppAt(`${ADDRESS}/settings`);
    await screen.findByRole('link', { name: 'Overview' });

    await userEvent.keyboard('gg');

    await screen.findByRole('heading', { level: 1, name: 'Overview' });
    expect(router.state.location.pathname).toBe(ADDRESS);
  });

  it('says what is wrong with a degraded cluster, for how long, why, and where to look', async () => {
    await open(
      overviewOf({
        health: {
          verdict: 'DEGRADED',
          level: 'DEGRADED',
          reachability: 'PARTIAL',
          nodes: { answered: 1, total: 2 },
          notes: ['backup did not answer: connection refused'],
          notesTruncated: 2,
          since: '2026-12-19T11:52:00Z',
          sinceKind: 'FIRST_SEEN',
          credentialRejections: [],
          action: { key: 'TOPOLOGY', label: 'Open Topology', path: 'topology' },
          silentNodes: [
            {
              id: 'u2',
              name: 'backup',
              state: 'NO_ANSWER',
              since: new Date(Date.now() - 12 * 60_000 - 5_000).toISOString(),
              sinceKind: 'FIRST_SEEN',
              reason: null,
              peers: [{ name: 'primary', serving: true }],
              role: 'BACKUP',
            },
          ],
        },
        attention: {
          state: 'OK',
          truncated: 3,
          sources: [],
          items: [
            {
              id: 'system:replicas',
              source: 'system',
              sourceLabel: 'Artemis',
              severity: 'CRITICAL',
              subject: 'orders',
              words: 'No replica is in step.',
              since: null,
              path: 'alerts?node=n2',
            },
          ],
        },
        nodes: {
          clusterWide: false,
          state: 'OK',
          truncated: 0,
          items: [
            { id: 'n1', name: 'primary', role: 'Broker', tone: 'WARN', state: 'Behind', answered: true },
            { id: 'n2', name: 'backup', role: 'Broker', tone: 'DANGER', state: 'Did not answer', answered: false },
          ],
        },
      }),
    );

    // Found, not seen to begin: a lower bound, and said as one.
    expect(screen.getByRole('link', { name: 'backup has not answered for at least 12 min' })).toHaveAttribute(
      'href',
      '/clusters/c1/topology?node=n2',
    );
    expect(screen.getByText('standby of primary, connection refused')).toBeInTheDocument();
    expect(screen.getByText('waiting, from 1 of 2 nodes')).toBeInTheDocument();
    expect(within(missing()).getByText('2 more on its health.')).toBeInTheDocument();
    expect(within(missing()).getByText('3 more need attention.')).toBeInTheDocument();
    const needs = screen.getByRole('region', { name: 'Needs you' });
    expect(within(needs).getByRole('link', { name: 'orders' })).toHaveAttribute('href', '/clusters/c1/alerts?node=n2');
    expect(within(needs).getByText('No replica is in step')).toBeInTheDocument();
    const nodes = screen.getByRole('list', { name: 'Nodes' });
    expect(within(nodes).getByText('no answer')).toBeInTheDocument();
    expect(within(nodes).getByText('Behind')).toBeInTheDocument();
    // The chart marks the same moment, and says no more of it.
    const hour = screen.getByRole('region', { name: 'Messages a second' });
    expect(await within(hour).findByText('backup found not answering')).toBeInTheDocument();
    expect(screen.queryByText('backup stopped answering')).not.toBeInTheDocument();
  });

  const endpoint = (id: string, name: string, over: Partial<NodePair['endpoints'][number]> = {}) => ({
    id,
    name,
    haRole: 'PRIMARY',
    state: 'STARTED',
    active: true,
    versionSupport: 'SUPPORTED' as const,
    urlSource: 'SEED' as const,
    coreUrlManual: false,
    manageable: true,
    ...over,
  });
  const pairOf = (...endpoints: NodePair['endpoints']): NodePair[] => [
    { artemisNodeId: null, splitBrain: 'NONE', replicationBehind: false, endpoints },
  ];
  const onNode = (nodeName: string, waiting: number) => {
    const row = queue('orders', waiting);
    return { ...row, perNode: [{ ...row.perNode[0], nodeName }] };
  };

  it('gives the lane to the node that took over, not to the dead one that still reads as active', async () => {
    await open(overviewOf(), {
      subscriptions: [onNode('pay-b2', 900)],
      pairs: pairOf(endpoint('n1', 'pay-b1', { lastError: 'timed out' }), endpoint('n2', 'pay-b2')),
    });
    const nodes = await screen.findByRole('list', { name: 'Nodes' });
    await waitFor(() => expect(within(nodes).getAllByRole('listitem')).toHaveLength(1));
    expect(within(nodes).getByRole('link', { name: 'pay-b2' })).toBeInTheDocument();
    expect(within(nodes).getByText('900')).toBeInTheDocument();
  });

  it('keeps the warning of a node that the overview calls by its number and Topology by its name', async () => {
    await open(
      overviewOf({
        nodes: {
          ...overviewOf().nodes,
          items: [{ id: '1', name: '1', role: 'Broker', tone: 'WARN', state: 'Out of sync', answered: true }],
        },
      }),
      { pairs: pairOf(endpoint('n1', 'broker-1', { artemisNodeId: '1' })) },
    );
    const nodes = await screen.findByRole('list', { name: 'Nodes' });
    await within(nodes).findByText('broker-1');
    expect(within(nodes).getByText('Out of sync')).toBeInTheDocument();
  });

  it('gives each node of a split brain its own lane and calls neither a standby', async () => {
    await open(overviewOf(), { pairs: pairOf(endpoint('n1', 'pay-b1'), endpoint('n2', 'pay-b2')) });
    const nodes = await screen.findByRole('list', { name: 'Nodes' });
    await within(nodes).findByText('pay-b2');
    expect(within(nodes).getAllByRole('listitem')).toHaveLength(2);
    expect(within(nodes).queryByText('standby')).not.toBeInTheDocument();
  });

  const three = ['broker-1', 'broker-2', 'broker-3'];

  it('draws no lane and no amount on a node where the system answers for the cluster as a whole', async () => {
    const base = overviewOf({ system: KAFKA_SYSTEM });
    // As the server files it: everything under the first member.
    const row = queue('analytics', 5_600, { clusterWide: true, nodesPresent: 3, nodesTotal: 3 });
    await open(overviewOf({ system: KAFKA_SYSTEM, nodes: { ...base.nodes, items: [], clusterWide: true } }), {
      subscriptions: [{ ...row, perNode: [{ ...row.perNode[0], nodeName: 'broker-1' }] }],
      pairs: three.flatMap((name) => pairOf(endpoint(name, name))),
    });
    const nodes = await screen.findByRole('list', { name: 'Nodes' });
    await within(nodes).findByRole('link', { name: 'broker-3' });
    expect(await screen.findByRole('link', { name: 'analytics' })).toBeInTheDocument();
    expect(
      within(nodes)
        .getAllByRole('listitem')
        .map((li) => li.textContent.trim()),
    ).toEqual(three);
  });

  it('leaves out a port that every node has, and keeps the whole name for its link', async () => {
    await open(overviewOf({ nodes: { ...overviewOf().nodes, items: [] } }), {
      pairs: pairOf(endpoint('n1', 'pay-b1:61616'), endpoint('n2', 'pay-b2:61616', { active: false })),
    });
    const nodes = await screen.findByRole('list', { name: 'Nodes' });
    const link = await within(nodes).findByRole('link', { name: 'pay-b2:61616' });
    expect(link).toHaveTextContent(/^pay-b2$/);
    expect(link).toHaveAttribute('title', 'pay-b2:61616');
  });

  it('says once how many nodes answered, beside the figure that lacks the others', async () => {
    const said = '5 of 6 nodes answered.';
    const { health, nodes } = overviewOf();
    await open(
      overviewOf({
        partial: true,
        partialReasons: [said, 'Changes could not be read.'],
        health: { ...health, reachability: 'PARTIAL', nodes: { answered: 5, total: 6 } },
        nodes: { ...nodes, state: 'PARTIAL', reason: said },
      }),
    );
    expect(screen.getByText('waiting, from 5 of 6 nodes')).toBeInTheDocument();
    expect(within(missing()).getByText('Changes could not be read.')).toBeInTheDocument();
    expect(screen.queryByText(said)).not.toBeInTheDocument();
  });

  it('claims nothing of a cluster whose subscriptions have not been read yet, and keeps no room for its chart', async () => {
    const base = overviewOf().figures;
    const reason = 'No subscription of this cluster has been read yet.';
    shellWith(() =>
      overviewOf({
        figures: {
          ...base,
          shared: [figure('backlog', 'Messages waiting', { value: null, accuracy: 'UNAVAILABLE', reason })],
          rate: { ...base.rate, state: 'UNAVAILABLE', points: [] },
          arriving: { perSecond: null, state: 'INSUFFICIENT', reason, atLeast: false },
          leaving: { perSecond: null, state: 'INSUFFICIENT', reason, atLeast: false },
        },
      }),
    );
    server.use(
      http.get(`*/api/v1/clusters/${CLUSTER}/metrics`, () =>
        HttpResponse.json({ from: '', to: '', step: 'PT1M', truncated: false, series: [] }),
      ),
    );
    renderAppAt(ADDRESS);

    expect(await screen.findByText('Nothing else is known to wait.')).toBeInTheDocument();
    const empty = await screen.findByText('No samples');
    expect(empty.parentElement!.style.blockSize).toBe('');
  });

  it('says how many dead letters there are even when a troubled queue holds as many', async () => {
    const { figures } = overviewOf();
    const shared = [
      ...figures.shared.filter((f) => f.key !== 'dead-letters'),
      figure('dead-letters', 'Dead letters', { value: 40 }),
    ];
    await open(overviewOf({ figures: { ...figures, shared } }), {
      subscriptions: [queue('orders', 40)],
      firing: [
        {
          seq: 3,
          ruleId: 'r1',
          clusterId: CLUSTER,
          ruleName: 'Backlog over 30',
          subjectKey: 'subscription:orders',
          severity: 'WARNING',
          value: 40,
          startedAt: new Date().toISOString(),
          resolvedAt: null,
        },
      ],
    });
    await screen.findAllByText(/backlog over 30/i);
    expect(figureOf('dead letters')).toHaveTextContent('40dead letters');
  });

  it('states every figure as unavailable, never zero, and lists the nodes, when no node answers', async () => {
    const reason = 'No node has answered, so nothing current can be read.';
    const unavailable = (key: string, label: string) =>
      figure(key, label, { value: null, accuracy: 'UNAVAILABLE', reason });
    const unread = { perSecond: null, state: 'UNAVAILABLE' as const, reason: 'No node answers now.', atLeast: false };
    await open(
      overviewOf({
        health: {
          verdict: 'UNREACHABLE',
          level: 'UNKNOWN',
          reachability: 'UNREACHABLE',
          nodes: { answered: 0, total: 2 },
          notes: ['primary did not answer: timed out'],
          notesTruncated: 0,
          lastSeenAt: '2026-12-19T11:40:00Z',
          credentialRejections: [],
          action: { key: 'TOPOLOGY', label: 'Open Topology', path: 'topology' },
          silentNodes: [],
        },
        figures: {
          ...overviewOf().figures,
          shared: [unavailable('backlog', 'Messages waiting'), unavailable('consumers', 'Consumers')],
          system: [],
          arriving: unread,
          leaving: unread,
        },
        nodes: {
          clusterWide: false,
          state: 'OK',
          truncated: 0,
          items: [
            { id: 'n1', name: 'primary', role: 'Broker', tone: 'DANGER', state: 'Did not answer', answered: false },
            { id: 'n2', name: 'backup', role: 'Broker', tone: 'DANGER', state: 'Did not answer', answered: false },
          ],
        },
      }),
    );

    expect(screen.getByRole('link', { name: 'prod does not answer' })).toHaveAttribute('href', '/clusters/c1/topology');
    expect(screen.getByText('none of its 2 nodes')).toBeInTheDocument();
    expect(within(missing()).getByText(/^Last answered .*:40:00\.$/)).toBeInTheDocument();
    expect(within(missing()).getByText('primary did not answer: timed out')).toBeInTheDocument();
    // The reason is said once for every figure that shares it.
    expect(within(missing()).getAllByText(reason)).toHaveLength(1);
    expect(screen.getByText('Unavailable', { selector: 'strong' })).toBeInTheDocument();
    expect(screen.getByText('Rates unknown')).toBeInTheDocument();
    expect(figureOf('consumers')).toHaveTextContent('Unavailableconsumers');
    expect(screen.queryByText('0')).not.toBeInTheDocument();
    const nodes = screen.getByRole('list', { name: 'Nodes' });
    expect(within(nodes).getAllByText('no answer')).toHaveLength(2);
    expect(within(nodes).getByRole('link', { name: 'primary' })).toBeInTheDocument();
  });

  it('says a cluster never reached has not been read yet, and where to fix the connection', async () => {
    await open(
      overviewOf({
        health: {
          verdict: 'NOT_CONTACTED',
          level: 'UNKNOWN',
          reachability: 'NEVER_CONTACTED',
          nodes: { answered: 0, total: 0 },
          notes: ['No endpoint has been contacted yet.'],
          notesTruncated: 0,
          credentialRejections: [],
          action: {
            key: 'CONNECTION_SETTINGS',
            label: 'Check the connection settings',
            path: 'settings?tab=clusters-connection',
          },
          silentNodes: [],
        },
        nodes: { clusterWide: false, state: 'OK', items: [], truncated: 0 },
      }),
    );

    expect(screen.queryByText('prod is healthy.')).not.toBeInTheDocument();
    for (const name of ['prod has not been read yet', 'Check the connection settings']) {
      expect(screen.getByRole('link', { name })).toHaveAttribute(
        'href',
        '/clusters/c1/settings?tab=clusters-connection',
      );
    }
  });

  it('opens with what was found and keeps why it matters beside it, not in the headline', async () => {
    await open(
      overviewOf({
        attention: {
          state: 'OK',
          truncated: 0,
          sources: [{ id: 'setup-review', label: 'Setup review', state: 'OK' }],
          items: [
            {
              id: 'setup-review:one-replica',
              source: 'setup-review',
              sourceLabel: 'Setup review',
              severity: 'CRITICAL',
              subject: '3 topics have one replica',
              words: 'When the broker that holds a partition stops, the partition cannot be written or read.',
              since: null,
              path: 'setup-review',
            },
          ],
        },
      }),
    );

    expect(screen.getByRole('link', { name: '3 topics have one replica' })).toBeInTheDocument();
    expect(
      screen.getByText('When the broker that holds a partition stops, the partition cannot be written or read.'),
    ).toBeInTheDocument();
  });

  it('draws once: not before the alerts that change its first line are read', async () => {
    shellWith(() => overviewOf());
    let answerNow = () => {};
    const held = new Promise<void>((resolve) => {
      answerNow = resolve;
    });
    server.use(
      http.get(`*/api/v1/clusters/${CLUSTER}/alerts/firing`, async () => {
        await held;
        return HttpResponse.json({ data: [], page: 1, pageSize: 50, count: 0, hasNext: false });
      }),
    );
    renderAppAt(ADDRESS);
    await screen.findByRole('heading', { level: 1, name: 'Overview' });
    await delay(300);
    expect(screen.queryByText('prod is healthy.')).not.toBeInTheDocument();
    answerNow();
    expect(await screen.findByText('prod is healthy.')).toBeInTheDocument();
  });

  it('does not wait for a list that never answers', async () => {
    shellWith(() => overviewOf());
    server.use(
      http.get(`*/api/v1/clusters/${CLUSTER}/topology`, async () => {
        await delay('infinite');
        return HttpResponse.json({});
      }),
    );
    renderAppAt(ADDRESS);
    expect(await screen.findByText('prod is healthy.', undefined, { timeout: 5_000 })).toBeInTheDocument();
  });

  it('does not call a cluster healthy when what needs attention is not all known, and says what is missing', async () => {
    await open(
      overviewOf({
        partial: true,
        partialReasons: ['Alerts did not answer within 1.5 s.'],
        attention: {
          state: 'PARTIAL',
          items: [],
          truncated: 0,
          sources: [
            { id: 'system', label: 'Artemis', state: 'OK' },
            { id: 'alerts', label: 'Alerts', state: 'UNAVAILABLE', reason: 'Alerts did not answer within 1.5 s.' },
          ],
        },
      }),
    );

    expect(screen.queryByText('prod is healthy.')).not.toBeInTheDocument();
    expect(screen.getByText('What needs attention on prod is not all known')).toBeInTheDocument();
    expect(within(missing()).getAllByText('Alerts did not answer within 1.5 s.')).toHaveLength(1);
  });

  it('says what alerts withheld and why, once, and never as no alerts, without asking for them', async () => {
    const asked: string[] = [];
    const note = ({ request }: { request: Request }) => {
      if (request.url.includes('/alerts/firing')) asked.push(request.url);
    };
    server.events.on('request:start', note);
    onTestFinished(() => server.events.removeListener('request:start', note));
    const base = overviewOf();
    await open(
      overviewOf({
        attention: {
          state: 'PARTIAL',
          items: [],
          truncated: 0,
          sources: [
            {
              id: 'alerts',
              label: 'Alerts',
              state: 'WITHHELD',
              reason: 'Alerts need alert:read on this cluster.',
              permission: 'alert:read',
            },
          ],
        },
        figures: {
          ...base.figures,
          shared: base.figures.shared.map((f) =>
            f.key === 'firing-alerts'
              ? figure('firing-alerts', 'Firing alerts', {
                  value: null,
                  accuracy: 'WITHHELD',
                  reason: 'Needs alert:read on this cluster.',
                })
              : f,
          ),
        },
      }),
      { firing: null },
    );

    expect(within(missing()).getByText('Not shown: Alerts need alert:read on this cluster.')).toBeInTheDocument();
    expect(screen.queryByText('prod is healthy.')).not.toBeInTheDocument();
    expect(asked.filter((url) => url.includes(`/clusters/${CLUSTER}/`))).toEqual([]);
  });

  it('says when the nodes could not be listed, and why', async () => {
    await open(
      overviewOf({
        nodes: {
          clusterWide: false,
          state: 'WITHHELD',
          reason: 'Node names need destination:read.',
          items: [],
          truncated: 0,
        },
      }),
    );

    expect(within(missing()).getByText('Node names need destination:read.')).toBeInTheDocument();
  });

  it('marks a total that leaves a subscription out as a floor, and a figure the system does not report as that', async () => {
    const base = overviewOf();
    await open(
      overviewOf({
        figures: {
          ...base.figures,
          shared: base.figures.shared.map((f) => {
            if (f.key === 'backlog') {
              return figure('backlog', 'Messages waiting', {
                value: 12400,
                unit: 'MESSAGES',
                accuracy: 'ESTIMATE',
                atLeast: true,
                reason: '2 subscriptions report no backlog.',
              });
            }
            if (f.key === 'in-flight') {
              return figure('in-flight', 'In flight', {
                value: null,
                accuracy: 'NOT_REPORTED',
                reason: 'RabbitMQ does not report in-flight messages per queue.',
              });
            }
            return f;
          }),
        },
      }),
      { subscriptions: [queue('unread', null), queue('orders', 12_400)] },
    );

    expect((await screen.findByText('≥')).closest('strong')).toHaveTextContent('≥ 12,400');
    expect(within(missing()).getByText('2 subscriptions report no backlog.')).toBeInTheDocument();
    expect(figureOf('in flight')).toHaveTextContent('Not reportedin flight');
    // The subscription nobody could read is listed as such, not left out and not empty.
    const waiting = screen.getByRole('region', { name: 'Largest backlogs' });
    expect(within(waiting).getByRole('link', { name: 'unread' }).closest('li')).toHaveTextContent('Unavailable');
  });

  it('lists what waits from the listing alone when no verdict could be read, and says no state it does not know', async () => {
    await open(overviewOf(), { subscriptions: [queue('orders', 900)], health: null });

    const line = (await screen.findByRole('link', { name: 'orders' })).closest('li') as HTMLElement;
    expect(line).toHaveTextContent('900');
    expect(within(line).queryByText('Steady')).not.toBeInTheDocument();
  });

  it('says why the backlogs could not be listed, never that nothing waits', async () => {
    await open(overviewOf(), { subscriptions: null, health: null });

    const waiting = screen.getByRole('region', { name: 'Largest backlogs' });
    expect(await within(waiting).findByText('The subscriptions could not be read.')).toBeInTheDocument();
    expect(within(waiting).queryByText('Nothing else waits.')).not.toBeInTheDocument();
  });

  it('names the alert that fires on a queue, with the queue and what waits in it', async () => {
    await open(overviewOf(), {
      subscriptions: [queue('orders', 900)],
      firing: [
        {
          seq: 3,
          ruleId: 'r1',
          clusterId: CLUSTER,
          ruleName: 'Backlog over 500',
          subjectKey: 'subscription:orders',
          severity: 'CRITICAL',
          value: 900,
          startedAt: new Date().toISOString(),
          resolvedAt: null,
        },
      ],
    });

    const cause = await screen.findByRole('link', { name: 'orders: backlog over 500, 900 waiting' });
    expect(cause).toHaveAttribute('href', '/clusters/c1/subscriptions?subscription=artemis.queue%2Forders');
    const happened = screen.getByRole('region', { name: 'What happened' });
    expect(within(happened).getByText('backlog over 500')).toBeInTheDocument();
  });

  const firingItem = (seq: number, subject: string) => ({
    id: `alerts:${seq}`,
    source: 'alerts',
    sourceLabel: 'Alerts',
    severity: 'WARNING' as const,
    subject,
    words: 'Firing, value 900',
    since: new Date().toISOString(),
    path: 'alerts',
  });
  const stalledItem = {
    id: 'stalled:artemis.queue/billing',
    source: 'stalled',
    sourceLabel: 'Stalled subscriptions',
    severity: 'WARNING' as const,
    subject: 'billing',
    words: 'Its consumers stopped taking messages.',
    since: null,
    path: 'subscriptions',
  };
  const withItems = (...items: ClusterOverviewView['attention']['items']) =>
    overviewOf({ attention: { ...overviewOf().attention, items } });

  it('says the new dead letters the server reports when consumer health cannot be read, and opens the queue', async () => {
    const item = {
      ...stalledItem,
      id: 'new-dead-letters:artemis.queue/DLQ',
      source: 'new-dead-letters',
      sourceLabel: 'New dead letters',
      subject: 'DLQ',
      words: '12 new dead letters, 4,210 waiting',
    };
    await open(withItems(item), { subscriptions: [queue('DLQ', 4_210)], health: null });

    const link = screen.getByRole('link', { name: 'DLQ: 12 new dead letters, 4,210 waiting' });
    expect(link).toHaveAttribute('href', expect.stringContaining('DLQ'));
  });

  it('says a stalled subscription the server reports when consumer health cannot be read, and what failed', async () => {
    await open(withItems(stalledItem), { subscriptions: [queue('billing', 40)], health: null });

    const cause = await screen.findByRole('link', { name: 'billing: Its consumers stopped taking messages' });
    expect(cause).toHaveAttribute('href', '/clusters/c1/subscriptions?subscription=artemis.queue%2Fbilling');
    expect(await within(missing()).findByText('How subscriptions are consumed could not be read.')).toBeInTheDocument();
    expect(screen.queryByText('prod is healthy.')).not.toBeInTheDocument();
  });

  it('says an alert the server reports while its name loads, and never calls the cluster healthy meanwhile', async () => {
    shellWith(() => withItems(firingItem(3, 'Backlog over 500 · subscription:orders')));
    server.use(
      http.get(`*/api/v1/clusters/${CLUSTER}/alerts/firing`, async () => {
        await delay('infinite');
        return HttpResponse.json({});
      }),
    );
    renderAppAt(ADDRESS);

    expect(await screen.findByRole('link', { name: /^Backlog over 500 · subscription:orders: / })).toBeInTheDocument();
    expect(screen.queryByText('prod is healthy.')).not.toBeInTheDocument();
  });

  it('says an alert once: by name when its line is drawn, by the server when the list does not hold it', async () => {
    await open(
      withItems(firingItem(3, 'Backlog over 500 · subscription:orders'), firingItem(4, 'Clock skew · node:n1')),
      {
        subscriptions: [queue('orders', 900)],
        firing: [
          {
            seq: 3,
            ruleId: 'r1',
            clusterId: CLUSTER,
            ruleName: 'Backlog over 500',
            subjectKey: 'subscription:orders',
            severity: 'WARNING',
            value: 900,
            startedAt: new Date().toISOString(),
            resolvedAt: null,
          },
        ],
      },
    );

    await screen.findByRole('link', { name: 'orders: backlog over 500, 900 waiting' });
    expect(screen.queryByText(/^Backlog over 500 · /)).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Clock skew · node:n1' })).toBeInTheDocument();
  });

  it('names each list that could not be read', async () => {
    await open(overviewOf(), { subscriptions: null, health: null, firing: null });
    server.use(http.get(`*/api/v1/clusters/${CLUSTER}/topology`, () => HttpResponse.json({}, { status: 500 })));

    for (const words of [
      'The largest backlogs could not be read.',
      'How subscriptions are consumed could not be read.',
      'The names of the firing alerts could not be read.',
    ]) {
      expect(
        await within(await screen.findByRole('list', { name: 'What is not shown' })).findByText(words),
      ).toBeInTheDocument();
    }
  });

  it('says consumer health is off, and not that it failed, where the server does not judge', async () => {
    const base = overviewOf().attention;
    const attention = { ...base, sources: base.sources.filter((s) => s.id !== 'stalled') };
    await open(overviewOf({ attention }), { subscriptions: [queue('orders', 1)], health: null });

    expect(await screen.findByText('Consumer health is turned off in this installation.')).toBeInTheDocument();
  });

  it('opens with a split brain before the node that does not answer', async () => {
    const note = 'Both nodes of a pair serve at once.';
    await open(
      overviewOf({
        health: {
          ...overviewOf().health,
          verdict: 'CRITICAL',
          level: 'CRITICAL',
          reachability: 'PARTIAL',
          nodes: { answered: 1, total: 2 },
          notes: [note],
          silentNodes: [{ id: 'u2', name: 'backup', state: 'NO_ANSWER', peers: [], reason: null }],
        },
      }),
    );
    expect(screen.getByText('prod: both nodes of a pair serve at once', { selector: 'p > a' })).toBeInTheDocument();
    const needs = screen.getByRole('region', { name: 'Needs you' });
    expect(within(needs).getByRole('link', { name: 'backup' })).toBeInTheDocument();
  });

  it('marks both rates as a floor when they leave a node out', async () => {
    const base = overviewOf();
    const { arriving, leaving } = base.figures;
    await open(
      overviewOf({
        health: { ...base.health, reachability: 'PARTIAL', nodes: { answered: 1, total: 2 } },
        figures: { ...base.figures, arriving: { ...arriving, atLeast: true }, leaving: { ...leaving, atLeast: true } },
      }),
    );
    expect(screen.getByText('182.5').closest('b')).toHaveTextContent('≥ 182.5');
    expect(screen.getByText('180').closest('b')).toHaveTextContent('≥ 180');
    // An empty list is no answer while a node is silent.
    expect(await screen.findByText('Nothing else is known to wait.')).toBeInTheDocument();
  });

  it('lists what happened with who did it and how it ended, and links the whole history', async () => {
    await open(
      overviewOf({
        activity: {
          state: 'OK',
          sources: [
            { id: 'changes', label: 'Console changes', state: 'OK' },
            { id: 'events', label: 'Broker events', state: 'OK' },
          ],
          items: [
            {
              id: 'changes:1',
              source: 'changes',
              kind: 'CHANGE',
              at: '2026-12-19T12:03:00Z',
              words: 'Purge subscription orders.dlq',
              action: 'PURGE_SUBSCRIPTION',
              target: 'orders.dlq',
              actor: 'maryam',
              outcome: 'FAILED',
              path: 'audit?event=1',
            },
            {
              id: 'events:9',
              source: 'events',
              kind: 'BROKER_EVENT',
              at: '2026-12-19T12:02:00Z',
              words: 'Consumer closed on orders',
              path: 'events',
            },
          ],
        },
      }),
    );

    const happened = screen.getByRole('region', { name: 'What happened' });
    const change = within(happened).getByRole('link', { name: 'orders.dlq' });
    expect(change).toHaveAttribute('href', '/clusters/c1/audit?event=1');
    expect(change.closest('li')).toHaveTextContent('orders.dlq purged, failedmaryam');
    expect(within(happened).getByRole('link', { name: 'Consumer closed on orders' })).toHaveAttribute(
      'href',
      '/clusters/c1/events',
    );
    expect(within(happened).getByRole('link', { name: 'All changes in Audit' })).toBeInTheDocument();
    expect(within(happened).getByRole('link', { name: 'All broker events' })).toBeInTheDocument();
  });

  it('says what is missing from what happened, never that nothing did', async () => {
    await open(
      overviewOf({
        activity: {
          state: 'PARTIAL',
          items: [],
          sources: [
            { id: 'changes', label: 'Console changes', state: 'WITHHELD', reason: 'The audit is not yours to read.' },
          ],
        },
      }),
    );
    expect(screen.getByText('Not shown: The audit is not yours to read.')).toBeInTheDocument();
    expect(screen.queryByText('Nothing has changed.')).not.toBeInTheDocument();
  });

  it('opens a node in Topology from its name, by keyboard, and counts the ones it does not draw', async () => {
    await open(
      overviewOf({
        nodes: {
          clusterWide: false,
          state: 'OK',
          truncated: 5,
          items: Array.from({ length: 12 }, (_, i) => ({
            id: `n${i}`,
            name: `broker-${i}`,
            role: 'Broker',
            tone: i === 11 ? ('WARN' as const) : ('OK' as const),
            state: i === 11 ? 'Fenced' : 'Serving',
            answered: true,
          })),
        },
      }),
    );

    const nodes = screen.getByRole('list', { name: 'Nodes' });
    const first = within(nodes).getByRole('link', { name: 'broker-0' });
    expect(first).toHaveAttribute('href', '/clusters/c1/topology?node=n0');
    first.focus();
    expect(first).toHaveFocus();
    // The one that is not well is drawn before the ones that are.
    expect(within(nodes).getByText('Fenced')).toBeInTheDocument();
    expect(within(nodes).getByRole('link', { name: '9 more' })).toHaveAttribute('href', '/clusters/c1/topology');
  });

  it.each([
    ['Apache Kafka', KAFKA_SYSTEM],
    ['RabbitMQ', RABBITMQ_SYSTEM],
  ])('says %s reports no rates and draws what waited instead', async (name, system) => {
    const none = {
      perSecond: null,
      state: 'NOT_REPORTED' as const,
      reason: `${name} does not report it.`,
      atLeast: false,
    };
    const base = overviewOf();
    await open(overviewOf({ system, figures: { ...base.figures, arriving: none, leaving: none } }));

    expect(screen.getByText('No rates reported')).toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 2, name: 'Messages waiting' })).toBeInTheDocument();
    expect(await screen.findByRole('img', { name: /^Messages waiting, last hour/ })).toBeInTheDocument();
    expect(figureOf('addresses')).toHaveTextContent('14addresses');
  });

  it('says the last hour could not be read, in its own place', async () => {
    await open(overviewOf(), { metrics: null });
    const hour = screen.getByRole('region', { name: 'Messages a second' });
    expect(await within(hour).findByText('The metrics could not be read.')).toBeInTheDocument();
    expect(screen.getByText('prod is healthy.')).toBeInTheDocument();
  });

  it('shows the failure and a way to retry when the first read fails, then the page when it succeeds', async () => {
    let attempt = 0;
    shellWith(() =>
      ++attempt === 1 ? HttpResponse.json({ status: 500, title: 'Internal error' }, { status: 500 }) : overviewOf(),
    );
    renderAppAt(ADDRESS);

    const retry = await screen.findByRole('button', { name: 'Retry' });
    expect(screen.queryByText('prod is healthy.')).toBeNull();
    await userEvent.click(retry);

    expect(await screen.findByText('prod is healthy.')).toBeInTheDocument();
  });

  it('keeps what it read when a refresh fails, and says it is not current', async () => {
    let attempt = 0;
    shellWith(() =>
      ++attempt === 1 ? overviewOf() : HttpResponse.json({ status: 500, title: 'Internal error' }, { status: 500 }),
    );
    renderAppAt(ADDRESS);
    await screen.findByText('prod is healthy.');

    // The window regains focus: the overview is read again.
    act(() => {
      focusManager.setFocused(false);
      focusManager.setFocused(true);
    });

    const notice = await screen.findByText('Not current');
    expect(notice).toBeInTheDocument();
    expect(screen.getByText(/It shows what was read at/)).toBeInTheDocument();
    expect(screen.getByText('12,400')).toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole('button', { name: 'Retry' })).toBeEnabled());
  });
});
