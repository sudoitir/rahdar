import { describe, expect, it, vi } from 'vitest';
import { screen, within } from '@testing-library/react';

import { renderWithProviders } from '../../test/render.tsx';

import type { SearchClusterPlan } from './api.ts';
import { PROD_EU, PROD_US, planOf } from './planFixture.ts';

vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  Link: ({ to, children, ...rest }: { to: string; children: React.ReactNode }) => (
    <a href={to} {...rest}>
      {children}
    </a>
  ),
}));

const { PlanTab } = await import('./PlanTab.tsx');

function clusterPlan(over: Partial<SearchClusterPlan> = {}): SearchClusterPlan {
  return {
    cluster: PROD_EU,
    source: 'BROKER',
    targets: [
      { subscription: 'orders', source: 'BROKER', estimate: { messages: 10, unavailableReason: null }, refused: null },
    ],
    pushed: ['priority > 4'],
    scanned: ["body->>'status' = 'FAILED'", 'correlationId LIKE ?'],
    timeBound: 'SELECTOR',
    estimate: { messages: 41000, unavailableReason: null },
    notices: [],
    ...over,
  } as SearchClusterPlan;
}

describe('PlanTab', () => {
  it('says there is no plan before a search has been planned, or when no cluster is searched', () => {
    const { unmount } = renderWithProviders(<PlanTab plan={null} />);
    expect(screen.getByText('No plan yet')).toBeInTheDocument();
    unmount();

    renderWithProviders(<PlanTab plan={planOf({ clusters: [] })} />);
    expect(screen.getByText('No plan yet')).toBeInTheDocument();
  });

  it('explains each cluster in words: the source, what the broker filters, what Rahdar evaluates, the time and the cost', () => {
    renderWithProviders(<PlanTab plan={planOf({ clusters: [clusterPlan()] })} />);

    expect(screen.getByRole('heading', { name: /prod-eu/ })).toBeInTheDocument();
    const list = screen.getByRole('group', { name: 'Plan for prod-eu' });
    expect(within(list).getByText('Live')).toBeInTheDocument();
    expect(within(list).getByText('priority > 4')).toBeInTheDocument();
    expect(within(list).getByText("body->>'status' = 'FAILED'")).toBeInTheDocument();
    expect(within(list).getByText('correlationId LIKE ?')).toBeInTheDocument();
    expect(within(list).getByText('In the selector')).toBeInTheDocument();
    expect(within(list).getByText('About 41,000 messages')).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Message index settings' })).not.toBeInTheDocument();
  });

  it('says "Nothing" where a cluster pushes or evaluates nothing, and states an unavailable estimate with its reason', () => {
    renderWithProviders(
      <PlanTab
        plan={planOf({
          clusters: [
            clusterPlan({
              source: 'INDEX',
              pushed: [],
              scanned: [],
              timeBound: 'NONE',
              estimate: { messages: null, unavailableReason: 'prod-eu did not report queue depth' },
            }),
          ],
        })}
      />,
    );

    const list = screen.getByRole('group', { name: 'Plan for prod-eu' });
    expect(within(list).getAllByText('Nothing')).toHaveLength(2);
    expect(within(list).getByText('Index')).toBeInTheDocument();
    expect(within(list).getByText('No time bound')).toBeInTheDocument();
    expect(within(list).getByText('Estimate unavailable: prod-eu did not report queue depth')).toBeInTheDocument();
  });

  it('says only that the estimate is unavailable when there is no reason', () => {
    renderWithProviders(
      <PlanTab plan={planOf({ clusters: [clusterPlan({ estimate: { messages: null, unavailableReason: null } })] })} />,
    );
    expect(screen.getByText('Estimate unavailable')).toBeInTheDocument();
  });

  it('links to the index settings where a scan or a refused target means capture would change the answer', () => {
    renderWithProviders(
      <PlanTab
        plan={planOf({
          clusters: [
            clusterPlan({ timeBound: 'SCAN' }),
            clusterPlan({
              cluster: PROD_US,
              targets: [
                {
                  subscription: 'orders',
                  source: 'BROKER',
                  estimate: { messages: null, unavailableReason: null },
                  refused: { code: 'X', message: 'refused', fix: null },
                },
              ],
            }),
          ],
        })}
      />,
    );

    const links = screen.getAllByRole('link', { name: 'Message index settings' });
    expect(links.map((l) => l.getAttribute('href'))).toEqual([
      '/clusters/c-eu/settings?tab=sql-index',
      '/clusters/c-us/settings?tab=sql-index',
    ]);
    expect(screen.getAllByText('Scanned')).toHaveLength(1);
  });

  it("lists a cluster's notices under its own name", () => {
    renderWithProviders(
      <PlanTab
        plan={planOf({
          clusters: [clusterPlan({ notices: [{ code: 'AT_REST', message: 'Values are read from the index.' }] })],
        })}
      />,
    );

    const notes = screen.getByRole('list', { name: 'Notes for prod-eu' });
    expect(within(notes).getByText('Values are read from the index.')).toBeInTheDocument();
  });
});
