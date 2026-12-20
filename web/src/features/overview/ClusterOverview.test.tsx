import { describe, expect, it } from 'vitest';
import { delay, http, HttpResponse } from 'msw';
import { focusManager } from '@tanstack/react-query';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { ledger } from '../../test/features.ts';
import { ARTEMIS_KINDS, ARTEMIS_SYSTEM, KAFKA_SYSTEM, RABBITMQ_SYSTEM } from '../../test/wire.ts';
import type { ClusterOverviewView } from './api.ts';
import { CLUSTER, figure, overviewOf, shellWith } from './fixtures.ts';

const ADDRESS = `/clusters/${CLUSTER}`;

async function open(overview: ClusterOverviewView = overviewOf()) {
  shellWith(() => overview);
  const app = renderAppAt(ADDRESS);
  await screen.findByText('as of', { exact: false });
  return app;
}

const figures = () => screen.getAllByRole('region', { name: 'Key figures' })[0];
const sharedTile = (label: string) => within(figures()).getByText(label).closest('div') as HTMLElement;

describe('ClusterOverview', () => {
  it('reads the page in the order an operator asks: health, attention, figures, activity, nodes', async () => {
    await open();

    expect(await screen.findByRole('region', { name: 'Health' })).toBeInTheDocument();
    const headings = screen.getAllByRole('heading').map((h) => [h.tagName, h.textContent]);
    expect(headings).toEqual([
      ['H1', 'Overview'],
      ['H2', 'Health'],
      ['H2', 'Needs attention'],
      ['H2', 'Key figures'],
      ['H2', 'Artemis figures'],
      ['H2', 'Recent activity'],
      ['H2', 'Nodes'],
    ]);
    expect(screen.getByText('Artemis · as of', { exact: false })).toBeInTheDocument();
    expect(screen.getByText('2 of 2 nodes answered')).toBeInTheDocument();
    expect(screen.getByText('Nothing needs attention.')).toBeInTheDocument();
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
    await screen.findByText('as of', { exact: false });

    await act(() => router.navigate({ to: '/clusters/c2' }));

    await waitFor(() => expect(router.state.location.pathname).toBe('/clusters/c2'));
    expect(screen.queryByText('as of', { exact: false })).not.toBeInTheDocument();
  });

  it('opens on g g from another view of the cluster', async () => {
    shellWith(() => overviewOf());
    const { router } = renderAppAt(`${ADDRESS}/settings`);
    await screen.findByRole('link', { name: 'Overview' });

    await userEvent.keyboard('gg');

    await screen.findByRole('heading', { level: 1, name: 'Overview' });
    expect(router.state.location.pathname).toBe(ADDRESS);
  });

  it('says a degraded cluster is degraded, why, and where to look', async () => {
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
        },
        attention: {
          state: 'OK',
          truncated: 3,
          sources: [],
          items: [
            {
              id: 'alerts:1',
              source: 'alerts',
              sourceLabel: 'Alert',
              severity: 'CRITICAL',
              subject: 'Backlog over 10,000 · orders',
              words: '12,400 messages waiting for 6 min',
              since: '2026-12-19T11:59:00Z',
              sinceKind: 'EXACT',
              path: 'alerts?node=n2',
            },
          ],
        },
      }),
    );

    const health = screen.getByRole('region', { name: 'Health' });
    expect(within(health).getByText('Degraded')).toBeInTheDocument();
    expect(within(health).getByText(/1 of 2 nodes answered · degraded since .*\(first seen\)/)).toBeInTheDocument();
    expect(within(health).getByText('backup did not answer: connection refused')).toBeInTheDocument();
    expect(within(health).getByText('and 2 more')).toBeInTheDocument();
    expect(within(health).getByRole('link', { name: 'Open Topology' })).toHaveAttribute(
      'href',
      '/clusters/c1/topology',
    );
    const attention = screen.getByRole('region', { name: 'Needs attention' });
    expect(within(attention).getByText('Critical')).toBeInTheDocument();
    expect(within(attention).getByRole('link', { name: 'Open Backlog over 10,000 · orders' })).toHaveAttribute(
      'href',
      '/clusters/c1/alerts?node=n2',
    );
    expect(within(attention).getByText(/3 more/)).toBeInTheDocument();
  });

  it('states every figure as unavailable, never zero, and lists the nodes, when no node answers', async () => {
    const unavailable = (key: string, label: string) =>
      figure(key, label, {
        value: null,
        accuracy: 'UNAVAILABLE',
        reason: 'No node has answered, so nothing current can be read.',
      });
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
        },
        figures: {
          ...overviewOf().figures,
          shared: ['backlog', 'consumers'].map((key) =>
            unavailable(key, key === 'backlog' ? 'Messages waiting' : 'Consumers'),
          ),
          system: [],
          rate: {
            state: 'UNAVAILABLE',
            reason: 'No node has answered.',
            windowSeconds: 3600,
            stepSeconds: 120,
            points: [],
          },
        },
        nodes: {
          state: 'OK',
          truncated: 0,
          items: [
            { id: 'n1', name: 'primary', role: 'Broker', tone: 'DANGER', state: 'Did not answer', answered: false },
            { id: 'n2', name: 'backup', role: 'Broker', tone: 'DANGER', state: 'Did not answer', answered: false },
          ],
        },
      }),
    );

    expect(screen.getByText('Unreachable')).toBeInTheDocument();
    expect(screen.getByText(/0 of 2 nodes answered · last answered/)).toBeInTheDocument();
    // Unavailable is a quiet mark that assistive technology reads as the word, with the reason said once under the band.
    expect(within(sharedTile('Messages waiting')).getByText('Unavailable')).toBeInTheDocument();
    expect(within(sharedTile('Consumers')).queryByText('0')).toBeNull();
    expect(screen.getByRole('list', { name: 'Why some key figures are not shown' })).toHaveTextContent(
      /^No node has answered, so nothing current can be read\.$/,
    );
    expect(within(sharedTile('Consumers')).getByText('Unavailable').closest('dd')).toHaveAccessibleDescription(
      'No node has answered, so nothing current can be read.',
    );
    // The nodes keep their table, each in the state "Did not answer".
    expect(screen.getByText('No node answered, so their state is not current.')).toBeInTheDocument();
    const nodes = screen.getByRole('table', { name: 'Nodes' });
    expect(within(nodes).getAllByText('Did not answer')).toHaveLength(2);
    expect(nodes).toHaveTextContent('primary');
  });

  it('says a cluster never reached has no nodes yet, and where to fix the connection', async () => {
    await open(
      overviewOf({
        health: {
          verdict: 'NOT_CONTACTED',
          level: 'UNKNOWN',
          reachability: 'NEVER_CONTACTED',
          nodes: { answered: 0, total: 0 },
          notes: ['Rahdar has not reached this cluster since it was registered.'],
          notesTruncated: 0,
          credentialRejections: [],
          action: {
            key: 'CONNECTION_SETTINGS',
            label: 'Check the connection settings',
            path: 'settings?tab=clusters-connection',
          },
        },
        nodes: { state: 'OK', items: [], truncated: 0 },
      }),
    );

    expect(screen.getByText('Not contacted yet')).toBeInTheDocument();
    expect(screen.getByText('0 of 0 nodes answered')).toBeInTheDocument();
    expect(screen.getByText('No nodes yet')).toBeInTheDocument();
    expect(screen.getByText('The nodes are listed here once Rahdar reaches the cluster.')).toBeInTheDocument();
    for (const link of screen.getAllByRole('link', { name: 'Check the connection settings' })) {
      expect(link).toHaveAttribute('href', '/clusters/c1/settings?tab=clusters-connection');
    }
  });

  it('does not call an incomplete attention list empty, and says what is missing where it is read', async () => {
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

    const attention = screen.getByRole('region', { name: 'Needs attention' });
    expect(within(attention).queryByText('Nothing needs attention.')).toBeNull();
    expect(within(attention).getByText(/this list is incomplete/)).toBeInTheDocument();
    expect(within(attention).getByText('Alerts did not answer within 1.5 s.')).toBeInTheDocument();
  });

  it('says what alerts withheld, and shows the firing figure as withheld, not as zero', async () => {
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
    );

    expect(screen.getByText('Not shown: Alerts need alert:read on this cluster.')).toBeInTheDocument();
    const tile = sharedTile('Firing alerts');
    expect(within(tile).getByText('Withheld').closest('dd')).toHaveAccessibleDescription(
      'Firing alerts: Needs alert:read on this cluster.',
    );
    expect(screen.getByRole('list', { name: 'Why some key figures are not shown' })).toHaveTextContent(
      'Firing alerts: Needs alert:read on this cluster.',
    );
  });

  it('says when the nodes could not be listed, and why', async () => {
    await open(
      overviewOf({
        nodes: { state: 'WITHHELD', reason: 'Node names need destination:read.', items: [], truncated: 0 },
      }),
    );

    expect(screen.getByText('Nodes not shown')).toBeInTheDocument();
    expect(screen.getByText('Node names need destination:read.')).toBeInTheDocument();
  });

  it('words a figure that is a floor, an estimate, and one the system does not report', async () => {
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
    );

    expect(
      within(sharedTile('Messages waiting')).getByText(
        (_, el) => el?.tagName === 'DD' && el.textContent === 'at least 12,400',
      ),
    ).toBeInTheDocument();
    expect(within(sharedTile('In flight')).getByText('Not reported')).toBeInTheDocument();
    expect(within(sharedTile('Messages added')).getByText(/182\.5/)).toBeInTheDocument();
  });

  it('lists recent activity with who did it and how it ended, and links the whole history', async () => {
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
              words: 'Purged orders.dlq',
              actor: 'maryam',
              outcome: 'FAILED',
              path: 'audit?event=1',
            },
          ],
        },
      }),
    );

    const activity = screen.getByRole('region', { name: 'Recent activity' });
    expect(within(activity).getByRole('link', { name: 'Purged orders.dlq' })).toHaveAttribute(
      'href',
      '/clusters/c1/audit?event=1',
    );
    expect(within(activity).getByText('Failed')).toBeInTheDocument();
    expect(within(activity).getByRole('link', { name: 'All changes in Audit' })).toBeInTheDocument();
    expect(within(activity).getByRole('link', { name: 'All broker events' })).toBeInTheDocument();
  });

  it('opens a node in Topology from its row, and says a version the node does not report', async () => {
    await open();

    const nodes = screen.getByRole('region', { name: 'Nodes' });
    expect(within(nodes).getByRole('link', { name: 'primary' })).toHaveAttribute(
      'href',
      '/clusters/c1/topology?node=n1',
    );
    expect(within(nodes).getByText('Not reported')).toBeInTheDocument();
    expect(within(nodes).getByText('2 of 2 answered')).toBeInTheDocument();
  });

  it.each([
    ['Apache Kafka', KAFKA_SYSTEM],
    ['RabbitMQ', RABBITMQ_SYSTEM],
    ['Artemis', { id: 'artemis', name: 'Artemis' }],
    ['Apache ActiveMQ Classic', { id: 'activemq', name: 'Apache ActiveMQ Classic' }],
  ])('names the system whose own figures it shows: %s', async (name, system) => {
    await open(overviewOf({ system }));

    expect(screen.getByRole('heading', { level: 2, name: `${name} figures` })).toBeInTheDocument();
    expect(screen.getByText(`${name} · as of`, { exact: false })).toBeInTheDocument();
  });

  it('shows the failure and a way to retry when the first read fails, then the page when it succeeds', async () => {
    let attempt = 0;
    shellWith(() =>
      ++attempt === 1 ? HttpResponse.json({ status: 500, title: 'Internal error' }, { status: 500 }) : overviewOf(),
    );
    renderAppAt(ADDRESS);

    const retry = await screen.findByRole('button', { name: 'Retry' });
    expect(screen.queryByText('Health')).toBeNull();
    await userEvent.click(retry);

    expect(await screen.findByText('as of', { exact: false })).toBeInTheDocument();
    expect(within(screen.getByRole('region', { name: 'Health' })).getByText('Healthy')).toBeInTheDocument();
  });

  it('keeps what it read when a refresh fails, and says it is not current', async () => {
    let attempt = 0;
    shellWith(() =>
      ++attempt === 1 ? overviewOf() : HttpResponse.json({ status: 500, title: 'Internal error' }, { status: 500 }),
    );
    renderAppAt(ADDRESS);
    await screen.findByText('as of', { exact: false });

    // The window regains focus: the overview is read again.
    act(() => {
      focusManager.setFocused(false);
      focusManager.setFocused(true);
    });

    const notice = await screen.findByText('Not current');
    expect(notice).toBeInTheDocument();
    expect(screen.getByText(/It shows what was read at/)).toBeInTheDocument();
    expect(within(screen.getByRole('region', { name: 'Health' })).getByText('Healthy')).toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole('button', { name: 'Retry' })).toBeEnabled());
  });
});
