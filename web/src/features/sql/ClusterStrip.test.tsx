import { describe, expect, it, vi } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';

import type { SearchClusterEvent } from './api.ts';
import { ClusterStrip, strippedOrder } from './ClusterStrip.tsx';
import { clusterEventOf } from './planFixture.ts';

const names = new Map([
  ['a', 'prod-eu'],
  ['b', 'prod-us'],
  ['c', 'stg-1'],
  ['d', 'kafka-1'],
  ['e', 'qa-legacy'],
]);

function strip(clusters: SearchClusterEvent[], props: Partial<Parameters<typeof ClusterStrip>[0]> = {}) {
  const handlers = { onFilter: vi.fn(), onRetry: vi.fn() };
  renderWithProviders(<ClusterStrip clusters={clusters} names={names} filter={null} {...handlers} {...props} />);
  return handlers;
}

describe('ClusterStrip', () => {
  it('orders failed, not searched, not supported, partial, running, queued, complete', () => {
    const ordered = strippedOrder([
      clusterEventOf('a', { state: 'COMPLETE' }),
      clusterEventOf('b', { state: 'QUEUED' }),
      clusterEventOf('c', { state: 'RUNNING' }),
      clusterEventOf('d', { state: 'PARTIAL' }),
      clusterEventOf('e', { state: 'NOT_SUPPORTED' }),
      clusterEventOf('f', { state: 'NOT_SEARCHED' }),
      clusterEventOf('g', { state: 'FAILED' }),
    ]);
    expect(ordered.map((c) => c.state)).toEqual([
      'FAILED',
      'NOT_SEARCHED',
      'NOT_SUPPORTED',
      'PARTIAL',
      'RUNNING',
      'QUEUED',
      'COMPLETE',
    ]);
  });

  it('says each state in words after the cluster name', () => {
    strip([
      clusterEventOf('a', { state: 'RUNNING', examined: 1204 }),
      clusterEventOf('b', { state: 'NOT_SEARCHED', reason: 'PERMISSION' }),
      clusterEventOf('c', { state: 'PARTIAL', matched: 18 }),
      clusterEventOf('d', { state: 'NOT_SUPPORTED' }),
      clusterEventOf('e', { state: 'COMPLETE', matched: 7, source: 'INDEX' }),
    ]);
    expect(screen.getByRole('button', { name: 'prod-eu Running 1,204' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'prod-us Not searched: no permission' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'stg-1 Partial 18 matched' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'kafka-1 Not supported' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'qa-legacy 7 matched Index' })).toBeInTheDocument();
  });

  it('tells an unreachable broker, a missing capture and an unmatched FROM apart', () => {
    strip([
      clusterEventOf('a', {
        state: 'NOT_SEARCHED',
        reason: 'UNREADABLE',
        cause: { code: 'UNREACHABLE', message: 'Connection refused', next: 'Start it' },
      }),
      clusterEventOf('b', { state: 'NOT_SEARCHED', reason: 'UNREADABLE' }),
      clusterEventOf('c', { state: 'NOT_SEARCHED', reason: 'UNMATCHED' }),
    ]);
    expect(screen.getByRole('button', { name: 'prod-eu Unreachable' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'prod-us Not searched: needs capture' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'stg-1 Not matched' })).toBeInTheDocument();
  });

  it('folds the complete clusters into one chip beyond eight, and lists them in a popover', async () => {
    const complete = Array.from({ length: 9 }, (_, i) => clusterEventOf(`x${i}`, { matched: i }));
    strip([clusterEventOf('a', { state: 'FAILED' }), ...complete]);
    expect(screen.getAllByRole('listitem')).toHaveLength(2);
    expect(screen.queryByRole('button', { name: /x0 0 matched/ })).toBeNull();
    await userEvent.click(screen.getByRole('button', { name: '+9 complete' }));
    expect(
      within(await screen.findByRole('list', { name: 'Complete clusters' })).getAllByRole('listitem'),
    ).toHaveLength(9);
  });

  it('keeps every chip separate at eight or fewer', () => {
    strip(Array.from({ length: 8 }, (_, i) => clusterEventOf(`x${i}`)));
    expect(screen.queryByRole('button', { name: /complete$/ })).toBeNull();
    expect(screen.getAllByRole('button')).toHaveLength(8);
  });

  it('marks the chip that filters the view as pressed and toggles it', async () => {
    const { onFilter } = strip([clusterEventOf('a'), clusterEventOf('b')], { filter: 'a' });
    expect(screen.getByRole('button', { name: /^prod-eu/ })).toHaveAttribute('aria-pressed', 'true');
    expect(screen.getByRole('button', { name: /^prod-us/ })).toHaveAttribute('aria-pressed', 'false');
    await userEvent.click(screen.getByRole('button', { name: /^prod-eu/ }));
    expect(onFilter).toHaveBeenCalledWith(null);
    await userEvent.click(screen.getByRole('button', { name: /^prod-us/ }));
    expect(onFilter).toHaveBeenCalledWith('b');
  });

  it('gives a failed chip its cause, the next step and Retry this cluster', async () => {
    const { onRetry } = strip([
      clusterEventOf('a', {
        state: 'FAILED',
        retryable: true,
        cause: {
          code: 'TIMEOUT',
          message: 'prod-eu did not answer in 10 s.',
          next: 'Try again, or narrow the time window.',
        },
      }),
    ]);
    await userEvent.click(screen.getByRole('button', { name: 'Why prod-eu failed' }));
    expect(await screen.findByText('prod-eu did not answer in 10 s.')).toBeInTheDocument();
    expect(screen.getByText('Try again, or narrow the time window.')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('menuitem', { name: 'Retry this cluster' }));
    expect(onRetry).toHaveBeenCalledWith('a');
  });
});
