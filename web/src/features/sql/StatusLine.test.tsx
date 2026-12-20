import { describe, expect, it, vi } from 'vitest';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';

import type { SearchClusterEvent, SearchDoneEvent, SearchProgressEvent } from './api.ts';
import { clusterEventOf } from './planFixture.ts';
import { StatusLine } from './StatusLine.tsx';
import type { StreamStatus } from './useSqlStream.ts';

const progress: SearchProgressEvent = {
  examined: 12_400,
  matched: 212,
  elapsedMs: 2_100,
  clustersDone: 1,
  clustersTotal: 2,
};
const done = (over: Partial<SearchDoneEvent> = {}): SearchDoneEvent => ({
  status: 'COMPLETE',
  bound: null,
  order: null,
  matchedAtLeast: 212,
  more: null,
  ...over,
});

type Props = Parameters<typeof StatusLine>[0];

function line(status: StreamStatus, props: Partial<Props> = {}) {
  const handlers = { onClearFilter: vi.fn(), onRetryFailed: vi.fn(), onLoadMore: vi.fn(), onDetails: vi.fn() };
  const ui = (p: Partial<Props>) => (
    <StatusLine
      status={status}
      clusters={[]}
      progress={progress}
      done={null}
      tail={null}
      shown={212}
      loadStep={2000}
      {...handlers}
      {...props}
      {...p}
    />
  );
  const view = renderWithProviders(ui({}));
  return { ...handlers, rerender: (p: Partial<Props>) => view.rerender(ui(p)) };
}

describe('StatusLine', () => {
  it('shows the figures of a running search in words and tabular figures', () => {
    line('running');
    expect(screen.getByText('Running')).toBeInTheDocument();
    expect(screen.getByText('12,400 examined')).toBeInTheDocument();
    expect(screen.getByText('212 matched')).toBeInTheDocument();
    expect(screen.getByText('2.1 s')).toBeInTheDocument();
  });

  it('names the rows on screen against the matches, so the line and the grid say one thing', () => {
    line('partial', {
      loaded: 176,
      shown: 176,
      done: done({ status: 'PARTIAL' }),
      progress: { ...progress, matched: 200 },
    });
    expect(screen.getByText('176 shown of 200 matched')).toBeInTheDocument();
  });

  it('says Partial, not Complete, when a cluster in scope was left out', () => {
    line('complete', {
      done: done(),
      clusters: [clusterEventOf('a'), clusterEventOf('b', { state: 'NOT_SEARCHED', reason: 'PERMISSION' })],
    });
    expect(screen.getByText('Partial')).toBeInTheDocument();
    expect(screen.queryByText('Complete')).not.toBeInTheDocument();
    expect(screen.getByText(/Searched 1 of 2 clusters; 1 left out/)).toBeInTheDocument();
  });

  it('shows no figures, and a word of its own, when no cluster was searched', () => {
    line('partial', {
      done: done({ status: 'PARTIAL' }),
      progress: { ...progress, examined: 0, matched: 0 },
      clusters: [clusterEventOf('a', { state: 'NOT_SEARCHED', reason: 'UNREADABLE' })],
    });
    expect(screen.getAllByText('Not searched')).toHaveLength(1);
    expect(screen.queryByText(/0 matched/)).toBeNull();
    expect(screen.queryByText('Partial')).toBeNull();
  });

  it('counts a down cluster in words', () => {
    line('partial', {
      done: done({ status: 'PARTIAL' }),
      clusters: [clusterEventOf('a', { state: 'FAILED' }), clusterEventOf('b', {})],
    });
    expect(screen.getByText('1 down')).toBeInTheDocument();
  });

  it('reads Stopped, never Complete, for a search the operator stopped, and keeps the rows', () => {
    line('stopped', { done: done({ status: 'STOPPED', bound: 'USER' }) });
    expect(screen.getByText('Stopped')).toBeInTheDocument();
    expect(screen.queryByText('Complete')).toBeNull();
    expect(screen.getByText('You stopped it at 2.1 s. The rows so far are kept.')).toBeInTheDocument();
  });

  it('says a scan cap and offers the next rows without calling it complete', async () => {
    const { onLoadMore } = line('stopped', {
      done: done({ status: 'STOPPED', bound: 'SCAN_CAP', matchedAtLeast: 5400, more: { cursor: 'c' } }),
      shown: 2000,
    });
    expect(screen.getByText('Scan cap reached. Showing 2,000. More may match.')).toBeInTheDocument();
    expect(screen.queryByText('Complete')).toBeNull();
    await userEvent.click(screen.getByRole('button', { name: 'Load next 2,000' }));
    expect(onLoadMore).toHaveBeenCalled();
  });

  it('offers the next rows after a row cap, which the server ends as partial', async () => {
    const { onLoadMore } = line('partial', {
      done: done({ status: 'PARTIAL', bound: 'ROW_CAP', matchedAtLeast: 2600, more: { cursor: 'c' } }),
      shown: 2000,
    });
    expect(screen.getByText('Row cap reached. Showing 2,000. More may match.')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Load next 2,000' }));
    expect(onLoadMore).toHaveBeenCalled();
  });

  it('offers Retry failed on a partial search and says how many clusters failed', async () => {
    const clusters: SearchClusterEvent[] = [
      clusterEventOf('a', { state: 'FAILED', retryable: true }),
      clusterEventOf('b'),
    ];
    const { onRetryFailed } = line('partial', { clusters, done: done({ status: 'PARTIAL' }) });
    expect(screen.getByText('1 of 2 clusters failed')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Retry failed' }));
    expect(onRetryFailed).toHaveBeenCalled();
  });

  it('announces transitions only, not the figures that tick', () => {
    const { rerender } = line('running');
    const region = screen.getByRole('status');
    expect(region).toHaveTextContent('Search started');
    rerender({ progress: { ...progress, examined: 30_000, matched: 400, elapsedMs: 2_600 } });
    expect(screen.getByRole('status')).toHaveTextContent('Search started');
    expect(screen.getByRole('status').textContent).not.toMatch(/\d/);
    rerender({ status: 'complete', done: done() });
    expect(screen.getByRole('status')).toHaveTextContent('Search complete');
    rerender({ status: 'stopped', done: done({ status: 'STOPPED', bound: 'USER' }) });
    expect(screen.getByRole('status')).toHaveTextContent('Search stopped');
  });

  it('marks a tail as a sample, never dismissable, with the held-back count', () => {
    line('tailing', { tail: { held: 12, gap: { messages: null, unavailableReason: null } } });
    expect(screen.getByText('Tailing')).toBeInTheDocument();
    expect(screen.getByText('Sample: messages consumed between reads are not shown')).toBeInTheDocument();
    expect(screen.getByText('12 held back by the rate cap')).toBeInTheDocument();
  });

  it('shows the view filter and clears it', async () => {
    const { onClearFilter } = line('complete', { filterName: 'prod-eu', done: done() });
    expect(screen.getByText('Showing prod-eu only')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Show every cluster, not prod-eu only' }));
    expect(onClearFilter).toHaveBeenCalled();
  });

  it('opens the outcome from Details', async () => {
    const { onDetails } = line('complete', { done: done() });
    await userEvent.click(screen.getByRole('button', { name: 'Details' }));
    expect(onDetails).toHaveBeenCalled();
  });
});
