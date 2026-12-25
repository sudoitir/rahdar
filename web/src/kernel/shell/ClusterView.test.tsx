import { describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen } from '@testing-library/react';

import { mockRabbitMqCluster } from '../../test/rabbitmqCluster.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';

/** The server hides what may not be read: the answer is that the cluster is not there. */
const hidden = () =>
  server.use(
    http.get('*/api/v1/clusters/r1/rabbitmq/bindings', () =>
      HttpResponse.json(
        { type: 'https://x/problems/not-found', title: 'Not found', status: 404, detail: 'cluster r1 does not exist.' },
        { status: 404 },
      ),
    ),
  );

describe('a view the operator may not read', () => {
  it.each(['', '?vhost=orders'])('names the missing permission at the address of the view%s', async (search) => {
    mockRabbitMqCluster(['cluster:read']);
    hidden();
    renderAppAt(`/clusters/r1/rabbitmq/bindings${search}`);

    expect(
      await screen.findByText('Ask an administrator for the destination:read permission on this cluster.'),
    ).toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 1, name: /Bindings/ })).toBeInTheDocument();
    expect(screen.queryByText(/does not exist/)).not.toBeInTheDocument();
    expect(screen.queryByText(/No binding/)).not.toBeInTheDocument();
  });

  it('leaves a view alone that a grant opens', async () => {
    mockRabbitMqCluster(['cluster:read', 'destination:read']);
    hidden();
    renderAppAt('/clusters/r1/rabbitmq/bindings');

    expect(await screen.findByText(/does not exist/)).toBeInTheDocument();
  });
});
