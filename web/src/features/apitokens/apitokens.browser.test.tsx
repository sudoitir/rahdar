import { describe, expect, it } from 'vitest';
import { screen } from '@testing-library/react';

import { Frame, renderThemed, settle } from '../../test/browser.tsx';
import { DataTable } from '../../ui/table/index.ts';
import type { TokenView } from './api.ts';
import { adminKeyColumns } from './columns.ts';

const key = (n: number): TokenView => ({
  id: `t${n}`,
  name: `qa-token-${n}-integration-token-integration-token-integration-token-`,
  prefix: 'as_gMNulTsIr4E',
  owner: 'admin',
  grants: [{ scopeType: 'GLOBAL', scopeId: '', action: 'cluster:read' }],
  mcpTools: [],
  createdAt: '2026-12-01T06:43:54Z',
  expiresAt: '2026-12-29T06:43:54Z',
  lastUsedAt: null,
  stale: false,
});

/** The page flags the keys nobody uses, so when each was last used is on it: beside the list of sections, at 1440 and 1280 px. */
describe.each([884, 724])("every user's keys in %i px", (width) => {
  it('say when each was last used, and stand clear of the rules of their row', async () => {
    renderThemed(
      <Frame width={width}>
        <DataTable
          variant="static"
          label="Keys"
          columns={adminKeyColumns({ controls: { onUsage: () => {}, onRevoke: () => {} } })}
          data={[key(1), key(2)]}
          rowKey={(t) => t.id}
          empty={null}
        />
      </Frame>,
      'light',
    );
    const table = await screen.findByRole('table');
    await settle(() => [...table.querySelectorAll('th')].map((th) => th.getBoundingClientRect().width).join());
    expect(screen.getByRole('columnheader', { name: 'Last used' })).toBeVisible();
    expect(screen.getByRole('columnheader', { name: 'Expires' })).toBeVisible();
    const prefix = screen.getAllByText('as_gMNulTsIr4E')[0]!;
    const row = prefix.closest('tr')!.getBoundingClientRect();
    expect(row.bottom - prefix.getBoundingClientRect().bottom).toBeGreaterThanOrEqual(4);
  });
});
