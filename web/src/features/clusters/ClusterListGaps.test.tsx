import { useState } from 'react';
import { createMemoryHistory, createRootRoute, createRouter, RouterProvider } from '@tanstack/react-router';
import { http, HttpResponse } from 'msw';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';

import { cursorPaged, type ListGap } from '../../kernel/api/paging.ts';
import { mockKafkaCluster } from '../../test/kafkaCluster.ts';
import { renderAppAt, renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { ClusterListGaps } from './ClusterListGaps.tsx';

const HIDDEN: ListGap = {
  certain: false,
  reason: 'Shows only the groups this account may see',
  grant: 'Describe on every group',
  snippet: "kafka-acls.sh --add --operation Describe --group '*'",
};
const SILENT: ListGap = { certain: true, reason: 'broker-2 did not answer. Its groups are missing.' };
const REDACTED: ListGap = {
  certain: false,
  reason: "This list may be incomplete. Someone who may read this cluster's settings can see why.",
};

/** The groups page over one list, whose gaps the test changes under it. */
function serve(first: ListGap[], permissions?: string[]) {
  const state = { gaps: first, checks: 0, answered: true, onCheck: () => {} };
  mockKafkaCluster(permissions);
  server.use(
    http.get('*/api/v1/clusters/k1/kafka/groups', () =>
      HttpResponse.json({ ...cursorPaged([]), ...(state.gaps.length > 0 ? { gaps: state.gaps } : {}) }),
    ),
    http.post('*/api/v1/clusters/k1/features/check', () => {
      state.checks += 1;
      state.onCheck();
      return HttpResponse.json({ answered: state.answered, features: {} });
    }),
  );
  renderAppAt('/clusters/k1/kafka/groups');
  return state;
}

describe('a list that may be short', () => {
  it('does not call itself empty, shows what to grant, and says when a check made it whole', async () => {
    const state = serve([HIDDEN]);
    state.onCheck = () => (state.gaps = []);
    expect(await screen.findByRole('region', { name: 'No groups this account may see' })).toHaveTextContent(
      'There may be others. Grant the access above, then check again.',
    );
    expect(screen.getByRole('button', { name: 'What to grant' })).toHaveAttribute('aria-expanded', 'true');
    expect(screen.getByRole('link', { name: 'Connection settings' })).toBeInTheDocument();

    screen.getByRole('button', { name: 'Check again' }).focus();
    await userEvent.keyboard('{Enter}');
    const answer = await screen.findByText('Checked. Nothing is known to be missing.');
    await waitFor(() => expect(answer).toHaveFocus());
    expect(screen.getByRole('region', { name: 'No consumer groups yet' })).toBeInTheDocument();
  });

  it('says when a check changed nothing, and when no broker answered it', async () => {
    const state = serve([HIDDEN]);
    const again = await screen.findByRole('button', { name: 'Check again' });
    await userEvent.click(again);
    expect(await screen.findByText('Checked. Nothing has changed.')).toBeInTheDocument();
    state.answered = false;
    await userEvent.click(again);
    expect(await screen.findByText('The brokers did not answer.')).toBeInTheDocument();
    expect(state.checks).toBe(2);
  });

  it('says nothing of a check of the cluster that was left', async () => {
    mockKafkaCluster();
    server.use(
      http.post('*/api/v1/clusters/k1/features/check', () => HttpResponse.json({ answered: true, features: {} })),
    );
    // As a page does: it stays mounted when the cluster is switched.
    function Page() {
      const [shown, show] = useState({ clusterId: 'k1', gaps: [HIDDEN] });
      return (
        <>
          <button onClick={() => show({ clusterId: 'k1', gaps: [] })}>grant</button>
          <button onClick={() => show({ clusterId: 'k2', gaps: [] })}>switch</button>
          <button onClick={() => show({ clusterId: 'k2', gaps: [HIDDEN] })}>lose</button>
          <ClusterListGaps {...shown} empty />
        </>
      );
    }
    const router = createRouter({ routeTree: createRootRoute({ component: Page }), history: createMemoryHistory() });
    renderWithProviders(<RouterProvider router={router} />);
    await userEvent.click(await screen.findByRole('button', { name: 'Check again' }));
    expect(await screen.findByText('Checked. Nothing has changed.')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'grant' }));
    expect(screen.getByText('Checked. Nothing is known to be missing.')).toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'switch' }));
    await waitFor(() => expect(screen.queryByText(/^Checked/)).not.toBeInTheDocument());
    await userEvent.click(screen.getByRole('button', { name: 'lose' }));
    expect(screen.getByText(HIDDEN.reason)).toBeInTheDocument();
    expect(screen.queryByText(/^Checked/)).not.toBeInTheDocument();
  });

  it('does not say the account sees none when a node was not read', async () => {
    serve([SILENT]);
    expect(await screen.findByRole('region', { name: 'No groups where Rahdar could look' })).toHaveTextContent(
      'There may be others.',
    );
    expect(screen.getByText(SILENT.reason)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'What to grant' })).not.toBeInTheDocument();
  });

  it('keeps the check visible and disabled for a reader who may not change the connection', async () => {
    serve([HIDDEN], ['cluster:read', 'subscription:read']);
    await waitFor(() => expect(screen.getByRole('button', { name: 'Check again' })).toBeDisabled());
    expect(screen.getByRole('button', { name: 'Why checking again is unavailable' })).toBeInTheDocument();
  });

  it('points a reader who may not see the settings nowhere they cannot go', async () => {
    serve([REDACTED], ['subscription:read']);
    expect(await screen.findByText(REDACTED.reason)).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('link', { name: 'Connection settings' })).not.toBeInTheDocument());
  });
});
