import { describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { cursorPaged } from '../../kernel/api/paging.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { mockKafkaCluster } from '../../test/kafkaCluster.ts';
import type { PartitionRow } from './placement.ts';

function partition(over: Partial<PartitionRow> = {}): PartitionRow {
  return {
    topic: 'orders',
    partition: 0,
    leader: 1,
    replicas: [2, 1],
    inSyncReplicas: [1],
    offlineReplicas: [2],
    logStartOffset: 10,
    logEndOffset: 40,
    sizeBytes: 100,
    replicasOnBroker: [
      { broker: 2, bytes: 100, offsetLag: 0, future: false },
      { broker: 1, bytes: 80, offsetLag: 3, future: true },
    ],
    preferredLeader: false,
    eligibleLeaderReplicas: null,
    localLogStartOffset: 10,
    tieredOffset: null,
    tieredOffsetReason: 'not tiered',
    logDirsUnavailable: null,
    ...over,
  };
}

function serve(items: PartitionRow[]) {
  mockKafkaCluster();
  server.use(
    http.get('*/api/v1/clusters/k1/kafka/topics/orders/partitions', () => HttpResponse.json(cursorPaged(items))),
  );
}

describe("a topic's partitions", () => {
  it('keeps replica order when the leader is the second replica, and says the preferred leader is not leading', async () => {
    serve([partition()]);
    renderAppAt('/clusters/k1/kafka/topics/orders');

    const grid = await screen.findByRole('grid', { name: 'Partitions of orders' });
    const replicas = within(grid).getByRole('gridcell', { name: /2: 100 bytes, lag 0/ });
    expect(replicas).toHaveTextContent('2: 100 bytes, lag 0 · 1: 80 bytes, lag 3, future');
    expect(within(grid).getByText('Broker 1, not preferred')).toBeInTheDocument();
    expect(within(grid).queryByRole('columnheader', { name: 'Eligible leaders' })).not.toBeInTheDocument();
  });

  it('names a log directory miss once, above the rows', async () => {
    const miss = 'Broker 3 did not answer describeLogDirs.';
    serve([
      partition({ partition: 0, logDirsUnavailable: miss }),
      partition({ partition: 1, logDirsUnavailable: miss }),
    ]);
    renderAppAt('/clusters/k1/kafka/topics/orders');

    const grid = await screen.findByRole('grid', { name: 'Partitions of orders' });
    expect(screen.getAllByText(`Sizes and lag are not shown: ${miss}`)).toHaveLength(1);
    expect(within(grid).queryByText(miss)).not.toBeInTheDocument();
  });

  it('says once that sizes and lag are not shown when the page names why, and never that partitions are missing', async () => {
    mockKafkaCluster();
    server.use(
      http.get('*/api/v1/clusters/k1/kafka/topics/orders/partitions', () =>
        HttpResponse.json({
          data: [partition({ logDirsUnavailable: 'broker 3: timed out' })],
          pageSize: 50,
          hasNext: false,
          next: null,
          unanswered: 'broker 3: timed out',
        }),
      ),
    );
    renderAppAt('/clusters/k1/kafka/topics/orders');

    await screen.findByRole('grid', { name: 'Partitions of orders' });
    expect(screen.getAllByText('Sizes and lag are not shown: broker 3: timed out')).toHaveLength(1);
    expect(screen.queryByText(/not listed|Not every broker answered/)).not.toBeInTheDocument();
  });

  it('says Kafka refused the account, with the command that grants it, and marks the sizes not readable', async () => {
    serve([
      partition({
        partition: 0,
        sizeBytes: null,
        replicasOnBroker: [{ broker: 2, bytes: null, offsetLag: null, future: false }],
        logDirsUnavailable:
          'refused: the account needs the Describe operation on the Cluster resource to read log directories',
      }),
    ]);
    const user = userEvent.setup();
    renderAppAt('/clusters/k1/kafka/topics/orders');

    const grid = await screen.findByRole('grid', { name: 'Partitions of orders' });
    expect(
      screen.getByText(
        'Kafka does not let this account describe log directories, so replica sizes and lag are not shown',
      ),
    ).toBeInTheDocument();
    expect(screen.getByText(/needs Describe on the cluster resource/)).toBeInTheDocument();
    expect(within(grid).getAllByText('Not readable').length).toBeGreaterThan(0);
    expect(within(grid).queryByText('Not reported')).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Show the command that grants it' }));
    expect(await screen.findByText(/--operation Describe --cluster/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Connection settings' })).toHaveAttribute(
      'href',
      '/clusters/k1/settings?tab=clusters-connection',
    );
  });

  it('shows the tiered-offset reason, not a made-up zero, when the partition is not tiered', async () => {
    serve([
      partition({
        partition: 4,
        leader: 1,
        replicas: [2, 1],
        inSyncReplicas: [1],
        offlineReplicas: [],
        logStartOffset: null,
        logEndOffset: null,
        sizeBytes: null,
        localLogStartOffset: null,
        replicasOnBroker: [
          { broker: 2, bytes: null, offsetLag: null, future: false },
          { broker: 1, bytes: 80, offsetLag: null, future: false },
        ],
        tieredOffset: null,
        tieredOffsetReason: 'not tiered',
      }),
    ]);
    renderAppAt('/clusters/k1/kafka/topics/orders');

    const grid = await screen.findByRole('grid', { name: 'Partitions of orders' });
    expect(within(grid).getByText('not tiered')).toBeInTheDocument();
    expect(within(grid).getByText(/size not reported/)).toBeInTheDocument();
    expect(within(grid).queryByText('0')).not.toBeInTheDocument();
  });

  it('shows the permission state, naming what Kafka said, when the broker refuses the account', async () => {
    mockKafkaCluster();
    server.use(
      http.get('*/api/v1/clusters/k1/kafka/topics/orders/partitions', () =>
        HttpResponse.json(
          {
            type: 'https://rahdar.dev/problems/broker-not-authorized',
            title: 'Broker refused this account',
            status: 422,
            brokerErrorKind: 'NOT_AUTHORIZED',
            system: 'Kafka',
            detail:
              'The account may not describeLogDirs: Kafka needs the Describe operation on the cluster resource for it',
          },
          { status: 422 },
        ),
      ),
    );
    renderAppAt('/clusters/k1/kafka/topics/orders');

    expect(
      await screen.findByText('Kafka does not let this account read the partitions of orders'),
    ).toBeInTheDocument();
    expect(screen.getByText(/The account may not describeLogDirs/)).toBeInTheDocument();
    expect(screen.queryByText('Broker refused this account')).not.toBeInTheDocument();
  });

  it('shows eligible leaders, in the order given, only when the field is present', async () => {
    serve([partition({ eligibleLeaderReplicas: [2, 1] })]);
    renderAppAt('/clusters/k1/kafka/topics/orders');

    const grid = await screen.findByRole('grid', { name: 'Partitions of orders' });
    expect(await within(grid).findByRole('columnheader', { name: 'Eligible leaders' })).toBeInTheDocument();
    expect(within(grid).getByText('2, 1')).toBeInTheDocument();
  });
});
