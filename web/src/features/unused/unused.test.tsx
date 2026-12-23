import { screen, within } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { describe, expect, it } from 'vitest';

import { mockKafkaCluster } from '../../test/kafkaCluster.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';

const ago = (days: number) => new Date(Date.now() - days * 86_400_000 - 60_000).toISOString();

function answer(over: object) {
  mockKafkaCluster();
  server.use(
    http.get('*/api/v1/clusters/k1/unused', () =>
      HttpResponse.json({
        clusterId: 'k1',
        at: ago(0),
        quietDays: 35,
        topics: true,
        judged: 9,
        notKnown: 0,
        unused: [],
        ...over,
      }),
    ),
  );
  renderAppAt('/clusters/k1/unused');
}

describe('the unused topics and queues', () => {
  it('says since when, what is left, and how many are not known', async () => {
    answer({
      notKnown: 4,
      unused: [
        { id: 'kafka.topic/invoices.old', name: 'invoices.old', waiting: null, since: ago(50), everUsed: true },
        { id: 'kafka.topic/never', name: 'never', waiting: 0, since: ago(40), everUsed: false },
      ],
    });

    const grid = await screen.findByRole('grid', { name: 'Unused topics and queues' });
    expect(await within(grid).findByRole('link', { name: 'invoices.old' })).toBeInTheDocument();
    expect(within(grid).getByText('50d ago')).toBeInTheDocument();
    expect(within(grid).getByText('Not counted')).toBeInTheDocument();
    expect(within(grid).getByText('Never in the 40d watched')).toBeInTheDocument();
    expect(screen.getByText('Readers without a consumer group are not seen')).toBeInTheDocument();
    expect(screen.getByText(/2 of 9 unused · 4 not known yet/)).toBeInTheDocument();
  });

  it('does not say that all is in use while some could not be judged', async () => {
    answer({ notKnown: 9 });
    expect(await screen.findByText('None found yet')).toBeInTheDocument();
    expect(screen.queryByText('Everything is in use')).not.toBeInTheDocument();
  });

  it('claims nothing of a cluster that was not read yet', async () => {
    answer({ judged: 0 });
    expect(await screen.findByText('Nothing to check yet')).toBeInTheDocument();
  });

  it('says when everything is in use', async () => {
    answer({});
    expect(await screen.findByText('Everything is in use')).toBeInTheDocument();
  });

  it('shows a failed read as an error', async () => {
    mockKafkaCluster();
    server.use(http.get('*/api/v1/clusters/k1/unused', () => HttpResponse.json({ status: 500 }, { status: 500 })));
    renderAppAt('/clusters/k1/unused');
    expect(await screen.findByRole('button', { name: /retry|try again/i })).toBeInTheDocument();
  });
});
