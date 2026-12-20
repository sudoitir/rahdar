import { describe, expect, it } from 'vitest';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';

import { OutcomeTab } from './OutcomeTab.tsx';
import { clusterEventOf, searchRowOf } from './planFixture.ts';

function tab(rows = [searchRowOf(1), searchRowOf(2), searchRowOf(3, { nodeId: 'n2', nodeName: 'broker-2' })]) {
  renderWithProviders(
    <OutcomeTab
      clusters={[clusterEventOf('c-eu'), clusterEventOf('c-us')]}
      refs={new Map()}
      rows={rows}
      tail={null}
      tailing={false}
      onRetry={() => undefined}
    />,
  );
}

describe('OutcomeTab', () => {
  it('expands a cluster to the nodes that delivered rows, with how many', async () => {
    tab();
    await userEvent.click(screen.getByRole('button', { name: 'Nodes of c-eu' }));
    expect(screen.getByRole('button', { name: 'Nodes of c-eu' })).toHaveAttribute('aria-expanded', 'true');
    expect(screen.getByText('2 nodes delivered rows')).toBeInTheDocument();
    expect(screen.getByText('broker-1')).toBeInTheDocument();
    expect(screen.getByText('2 rows read')).toBeInTheDocument();
    expect(screen.getByText('1 row read')).toBeInTheDocument();
  });

  it('says so when a cluster has delivered no row, instead of listing nothing', async () => {
    tab();
    await userEvent.click(screen.getByRole('button', { name: 'Nodes of c-us' }));
    expect(screen.getByText(/No node of this cluster has delivered a row/)).toBeInTheDocument();
  });
});
