import { describe, expect, it } from 'vitest';
import { cursorPaged } from '../../kernel/api/paging.ts';
import { ledger } from '../../test/features.ts';
import { http, HttpResponse } from 'msw';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { mockKafkaCluster } from '../../test/kafkaCluster.ts';

const exact = (value: number) => ({ value, accuracy: 'EXACT', reason: null, breakdown: false });

function group(id: string, over: object = {}) {
  return { id, type: 'classic', state: 'STABLE', members: 3, lag: exact(42), readOnly: null, ...over };
}

describe('the consumer groups', () => {
  it('lists groups with state, members and a lag that says how sure it is', async () => {
    mockKafkaCluster();
    server.use(
      http.get('*/api/v1/clusters/k1/kafka/groups', () =>
        HttpResponse.json({
          data: [
            group('billing'),
            group('audit', {
              state: 'PREPARING_REBALANCE',
              lag: {
                value: 12400,
                accuracy: 'ESTIMATE',
                reason: 'Two partitions have no committed offset.',
                breakdown: false,
              },
            }),
            group('shares', {
              type: 'share',
              lag: { value: null, accuracy: 'UNAVAILABLE', reason: 'Share groups have no lag.', breakdown: false },
              readOnly: 'Share group offsets cannot be reset.',
            }),
          ],
          pageSize: 50,
          hasNext: false,
          next: null,
        }),
      ),
    );
    renderAppAt('/clusters/k1/kafka/groups');

    const grid = await screen.findByRole('grid', { name: 'Consumer groups' });
    expect(await within(grid).findByRole('link', { name: 'billing' })).toHaveAttribute(
      'href',
      '/clusters/k1/kafka/groups/billing',
    );
    expect(within(grid).getByText('Rebalancing')).toBeInTheDocument();
    expect(within(grid).getByRole('button', { name: /^≈ 12.400.*estimate/ })).toBeInTheDocument();
    expect(within(grid).getByRole('button', { name: /^Unavailable.*why/ })).toBeInTheDocument();
    expect(within(grid).queryByText('0')).not.toBeInTheDocument();
  });

  it('reads the next page by cursor on request', async () => {
    mockKafkaCluster();
    const cursors: (string | null)[] = [];
    server.use(
      http.get('*/api/v1/clusters/k1/kafka/groups', ({ request }) => {
        const cursor = new URL(request.url).searchParams.get('cursor');
        cursors.push(cursor);
        return HttpResponse.json(cursor ? cursorPaged([group('second')]) : cursorPaged([group('first')], 'c2'));
      }),
    );
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/groups');

    await screen.findByRole('link', { name: 'first' });
    await user.click(screen.getByRole('button', { name: 'Load more groups' }));
    expect(await screen.findByRole('link', { name: 'second' })).toBeInTheDocument();
    expect(cursors).toEqual([null, 'c2']);
  });

  it('teaches what a group is when there are none, and says when a filter matches none', async () => {
    mockKafkaCluster();
    server.use(http.get('*/api/v1/clusters/k1/kafka/groups', () => HttpResponse.json(cursorPaged([]))));
    renderAppAt('/clusters/k1/kafka/groups');
    expect(await screen.findByText('No consumer groups yet')).toBeInTheDocument();

    const { unmount } = renderAppAt('/clusters/k1/kafka/groups?state=empty');
    expect(await screen.findByText('No group matches this filter')).toBeInTheDocument();
    unmount();
  });

  it('does not promise every group when a filter matches none and the list may be short', async () => {
    mockKafkaCluster();
    const gap = {
      certain: false,
      reason: 'Shows only the groups this account may see',
      grant: 'Describe',
      snippet: null,
    };
    server.use(
      http.get('*/api/v1/clusters/k1/kafka/groups', () => HttpResponse.json({ ...cursorPaged([]), gaps: [gap] })),
    );
    renderAppAt('/clusters/k1/kafka/groups?state=empty');
    expect(await screen.findByText('No group matches this filter')).toBeInTheDocument();
    expect(screen.getByText(/There may be others/)).toBeInTheDocument();
    expect(screen.queryByText('Clear it to see every group.')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Clear filters' })).toBeInTheDocument();
  });

  it('says why the groups could not be read, and retries', async () => {
    mockKafkaCluster();
    let failing = true;
    server.use(
      http.get('*/api/v1/clusters/k1/kafka/groups', () =>
        failing
          ? HttpResponse.json({ title: 'Error', detail: 'The group coordinator is not available.' }, { status: 502 })
          : HttpResponse.json(cursorPaged([group('billing')])),
      ),
    );
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/groups');
    expect(await screen.findByText(/The group coordinator is not available/)).toBeInTheDocument();
    failing = false;
    // The view's own Retry, named exactly: the banner under the header has a "Retry now" of its own when offline.
    await user.click(screen.getByRole('button', { name: /^(Try again|Retry)$/ }));
    expect(await screen.findByRole('link', { name: 'billing' })).toBeInTheDocument();
  });

  it('is not offered on a cluster of another system', async () => {
    mockKafkaCluster();
    server.use(
      http.get('*/api/v1/clusters/k1', () =>
        HttpResponse.json({
          id: 'k1',
          name: 'events',
          system: { id: 'artemis', name: 'Artemis' },
          kinds: [],
          topology: { clusterId: 'k1', nodes: [] },
          features: ledger({
            'kafka.groups': { state: 'NOT_APPLICABLE', label: 'Consumer groups', reason: 'Kafka only.' },
          }),
          health: {
            clusterId: 'k1',
            level: 'OK',
            liveEndpointNames: [],
            splitBrain: 'NONE',
            replicationBehind: false,
            notes: [],
          },
        }),
      ),
    );
    renderAppAt('/clusters/k1/kafka/groups');
    expect(await screen.findByText('Not on this cluster')).toBeInTheDocument();
  });
});
