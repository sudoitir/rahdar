import { describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { mockKafkaCluster } from '../../test/kafkaCluster.ts';

function detail(over: object = {}) {
  return {
    id: 'billing',
    type: 'classic',
    state: 'EMPTY',
    readOnly: null,
    members: [],
    sampledAt: new Date().toISOString(),
    topics: [
      {
        topic: 'orders',
        deleted: false,
        partitions: [
          { partition: 0, committed: 10, end: 100, lag: 90, reason: null },
          { partition: 1, committed: null, end: 50, lag: null, reason: 'No offset has been committed here.' },
        ],
      },
      {
        topic: 'old-orders',
        deleted: true,
        partitions: [{ partition: 0, committed: 5, end: 5, lag: 0, reason: null }],
      },
    ],
    ...over,
  };
}

function serve(group: object, handlers: Parameters<typeof server.use> = []) {
  mockKafkaCluster();
  server.use(
    http.get('*/api/v1/clusters/k1/kafka/groups/billing', () => HttpResponse.json(group)),
    ...handlers,
  );
}

describe('a consumer group', () => {
  it('shows every partition, a lag that could not be read with its reason, and a deleted topic as gone', async () => {
    serve(detail());
    renderAppAt('/clusters/k1/kafka/groups/billing');

    const table = await screen.findByRole('table', { name: 'orders partitions' });
    expect(within(table).getByText('Unavailable')).toBeInTheDocument();
    expect(within(table).getByText('No offset has been committed here.')).toBeInTheDocument();
    expect(screen.getByText('This topic was deleted')).toBeInTheDocument();
    expect(screen.getByText('No member is connected')).toBeInTheDocument();
  });

  it('keeps the button, disabled with the reason, for a group whose offsets cannot be changed', async () => {
    serve(detail({ type: 'share', readOnly: 'A share group has no offsets to reset.' }));
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/groups/billing');

    await screen.findByRole('button', { name: 'Reset offsets…' });
    await user.click(await screen.findByRole('button', { name: "Why resetting this group's offsets is unavailable" }));
    expect(await screen.findAllByText('A share group has no offsets to reset.')).not.toHaveLength(0);
  });

  it('keeps the button, disabled with the reason, for someone without the permission', async () => {
    mockKafkaCluster(['cluster:read', 'subscription:read']);
    server.use(http.get('*/api/v1/clusters/k1/kafka/groups/billing', () => HttpResponse.json(detail())));
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/groups/billing');

    await screen.findByRole('button', { name: 'Reset offsets…' });
    await user.click(await screen.findByRole('button', { name: "Why resetting this group's offsets is unavailable" }));
    expect(await screen.findByText(/You do not have the "Reset offsets" permission/)).toBeInTheDocument();
  });
});
