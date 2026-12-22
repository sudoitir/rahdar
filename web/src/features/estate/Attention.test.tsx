import { describe, expect, it, vi } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';
import type { EstateOverview } from './api.ts';
import { verdictSentence, type AttentionRowData } from './attentionVerdict.ts';

vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  Link: ({
    children,
    to,
    search,
    ...rest
  }: {
    children: React.ReactNode;
    to?: string;
    search?: Record<string, string>;
    className?: string;
    'aria-label'?: string;
  }) => (
    <a href={`${to ?? ''}${search ? `?${new URLSearchParams(search)}` : ''}`} {...rest}>
      {children}
    </a>
  ),
}));

const { Attention } = await import('./Attention.tsx');

const NOW = Date.parse('2026-12-05T10:00:00.000Z');

function item(over: Partial<AttentionRowData> & { subject: string }): AttentionRowData {
  return {
    kind: 'CLUSTER_DEGRADED',
    severity: 'warning',
    clusterId: over.subject,
    clusterName: over.subject,
    words: 'Degraded',
    since: null,
    target: { view: 'cluster', id: over.subject },
    ...over,
  };
}

function overview(
  items: AttentionRowData[],
  extra: { truncated?: number; partial?: boolean; partialReasons?: string[]; asOf?: string; clusters?: number } = {},
): EstateOverview {
  return {
    asOf: extra.asOf ?? '2026-12-05T09:59:50.000Z',
    partial: extra.partial ?? false,
    partialReasons: extra.partialReasons ?? [],
    totals: { clusters: extra.clusters ?? 24 },
    systems: [],
    stalled: { items: [], truncated: 0 },
    consumerHealthEnabled: true,
    attention: { items, truncated: extra.truncated ?? 0 },
  } as unknown as EstateOverview;
}

describe('Attention', () => {
  it('says nothing needs attention only after a whole read', () => {
    renderWithProviders(<Attention overview={overview([])} now={NOW} />);
    expect(screen.getByText('Nothing needs attention across 24 clusters.')).toBeInTheDocument();
    expect(screen.getByRole('region', { name: 'Needs attention' })).toBeInTheDocument();
  });

  it('names what could not be read instead of claiming nothing is wrong on a partial read', () => {
    renderWithProviders(
      <Attention
        overview={overview([], { partial: true, partialReasons: ['2 clusters did not answer.'] })}
        now={NOW}
      />,
    );
    expect(screen.getByText(/the read is incomplete: 2 clusters did not answer\./)).toBeInTheDocument();
    expect(screen.queryByText(/Nothing needs attention/)).not.toBeInTheDocument();
  });

  it('states a verdict, the cause, the environment and how long each finding has stood', () => {
    const items = [
      item({
        subject: 'kafka-prod-eu',
        severity: 'critical',
        words: '2 partitions have no leader',
        since: '2026-12-05T09:48:00.000Z',
        sinceKind: 'FIRST_SEEN',
        clusterId: 'k1',
      }),
      item({
        subject: 'artemis-pay',
        kind: 'CLUSTER_UNREACHABLE',
        severity: 'critical',
        words: 'No broker answers',
        clusterId: 'a1',
      }),
      item({
        subject: 'rabbit-orders',
        kind: 'ALERT',
        words: '3 alerts firing',
        since: '2026-12-05T09:22:00.000Z',
        sinceKind: 'EXACT',
        clusterId: 'r1',
        target: { view: 'alerts', id: 'r1' },
      }),
      item({
        subject: 'Purge orders',
        kind: 'APPROVAL',
        severity: 'info',
        clusterId: null,
        words: 'Waiting for your decision',
        target: { view: 'approval', id: 'a9' },
      }),
    ];
    renderWithProviders(<Attention overview={overview(items)} now={NOW} />);

    expect(
      screen.getByText('3 clusters need attention: 1 critical, 1 unreachable, 1 warning. 1 held operation.'),
    ).toBeInTheDocument();
    expect(screen.getByText('2 partitions have no leader')).toBeInTheDocument();
    expect(screen.getByText('Unreachable')).toBeInTheDocument();
    expect(screen.getByText(/Seen since \d\d:\d\d, the first time this server saw it/)).toBeInTheDocument();
    expect(screen.getAllByText('Since unknown', { selector: 'span' })).toHaveLength(2);
    expect(screen.getByRole('link', { name: 'Open rabbit-orders' })).toHaveAttribute('href', '/alerts?cluster=r1');
    expect(screen.getByRole('link', { name: 'Open Purge orders' })).toHaveAttribute('href', '/operations/a9');
  });

  it('shows eight rows, keeps focus on the control that shows the rest, and calls it Hide', async () => {
    const user = userEvent.setup();
    const items = Array.from({ length: 11 }, (_, i) => item({ subject: `cluster-${i}`, words: `cause ${i}` }));
    renderWithProviders(<Attention overview={overview(items, { truncated: 4 })} now={NOW} />);

    expect(screen.getByRole('region', { name: 'Needs attention' })).toHaveTextContent('8 of 15');
    expect(screen.getByText('cause 7')).toBeInTheDocument();
    expect(screen.queryByText('cause 8')).not.toBeInTheDocument();
    expect(screen.getByText(/4 more findings are not listed/)).toBeInTheDocument();

    const show = screen.getByRole('button', { name: 'Show 3 more' });
    expect(show).toHaveAttribute('aria-expanded', 'false');
    show.focus();
    await user.keyboard('{Enter}');
    expect(screen.getByText('cause 10')).toBeInTheDocument();
    const hide = screen.getByRole('button', { name: 'Hide' });
    expect(hide).toBe(show);
    expect(hide).toHaveFocus();
    expect(hide).toHaveAttribute('aria-expanded', 'true');
  });

  it('announces a finding that arrives, marks it New and never animates it', () => {
    const first = [item({ subject: 'one', words: 'cause one' })];
    const { rerender, container } = renderWithProviders(<Attention overview={overview(first)} now={NOW} />);
    expect(screen.queryByText('New')).not.toBeInTheDocument();

    const second = [...first, item({ subject: 'two', words: 'cause two' })];
    rerender(<Attention overview={overview(second, { asOf: '2026-12-05T10:00:05.000Z' })} now={NOW} />);

    expect(screen.getByText('New')).toBeInTheDocument();
    expect(screen.getByRole('status')).toHaveTextContent('1 new finding: two');
    expect(container.querySelector('[data-new]')).toBeNull();

    rerender(<Attention overview={overview(second, { asOf: '2026-12-05T10:00:20.000Z' })} now={NOW} />);
    expect(screen.queryByText('New')).not.toBeInTheDocument();
  });

  it('shows an environment name beside its cluster when it is given one', () => {
    const o = overview([item({ subject: 'kafka-prod-eu', clusterId: 'k1' })]);
    (o as unknown as { systems: unknown[] }).systems = [
      { system: { id: 'kafka', name: 'Kafka' }, clusters: [{ id: 'k1', environmentId: 'e1' }] },
    ];
    renderWithProviders(<Attention overview={o} now={NOW} environmentNames={new Map([['e1', 'prod']])} />);
    const row = screen.getByRole('row', { name: /kafka-prod-eu/ });
    expect(within(row).getByText('prod')).toBeInTheDocument();
  });
});

it("gives a finding's cluster its system mark and a link to the cluster, and leaves a held operation bare", () => {
  const o = overview([
    item({ subject: 'kafka-prod-eu', clusterId: 'k1' }),
    item({
      subject: 'Purge orders',
      kind: 'APPROVAL',
      severity: 'info',
      clusterId: null,
      target: { view: 'approval', id: 'a9' },
    }),
  ]);
  (o as unknown as { systems: unknown[] }).systems = [
    { system: { id: 'kafka', name: 'Apache Kafka' }, clusters: [{ id: 'k1', environmentId: null }] },
  ];
  renderWithProviders(<Attention overview={o} now={NOW} />);
  const row = screen.getByRole('row', { name: /kafka-prod-eu/ });
  expect(within(row).getByRole('img', { name: 'Apache Kafka' })).toHaveTextContent('K');
  expect(within(row).getByRole('link', { name: 'kafka-prod-eu' })).toHaveAttribute('href', '/clusters/k1');
  const held = screen.getByRole('row', { name: /Purge orders/ });
  expect(within(held).queryByRole('img')).not.toBeInTheDocument();
  expect(within(held).queryByRole('link', { name: 'Purge orders' })).not.toBeInTheDocument();
});

describe('verdictSentence', () => {
  it('counts a cluster once, by its worst finding', () => {
    const items = [
      item({ subject: 'a', clusterId: 'a', severity: 'warning', kind: 'ALERT' }),
      item({ subject: 'a', clusterId: 'a', severity: 'critical' }),
    ];
    expect(verdictSentence(items, 0)).toBe('1 cluster needs attention: 1 critical.');
  });

  it('says at least when findings were cut', () => {
    expect(verdictSentence([item({ subject: 'a' })], 3)).toBe('At least 1 cluster needs attention: 1 warning.');
  });
});
