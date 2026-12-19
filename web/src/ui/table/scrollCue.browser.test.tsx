import { describe, expect, it } from 'vitest';
import { screen } from '@testing-library/react';

import { Frame, renderThemed, settle } from '../../test/browser.tsx';
import { DataTable, type Column } from './index.ts';

interface Row {
  id: string;
  name: string;
}

const COLUMNS: Column<Row>[] = [
  { id: 'name', header: 'Name', accessor: (r) => r.name, kind: 'text', priority: 'essential' },
];
const ROWS: Row[] = Array.from({ length: 12 }, (_, i) => ({ id: `r${i}`, name: `row ${i}` }));

/** A capped list cut by its frame says it goes on, and stops saying so at its end. */
describe('a capped table that scrolls', () => {
  it('fades the edge with rows hidden past it, and not once the last row is in view', async () => {
    renderThemed(
      <Frame width={600}>
        <DataTable
          variant="static"
          label="Things"
          storageKey="test.scroll-cue"
          height={{ maxRows: 4 }}
          columns={COLUMNS}
          data={ROWS}
          rowKey={(r) => r.id}
          empty={null}
        />
      </Frame>,
      'light',
    );
    const frame = await screen.findByRole('region', { name: 'Things, scrollable' });
    await settle(() => String(frame.scrollHeight));
    expect(frame).toHaveAttribute('data-fade-end');
    expect(frame).not.toHaveAttribute('data-fade-start');

    frame.scrollTop = frame.scrollHeight;
    await settle(() => String(frame.scrollTop));
    expect(frame).not.toHaveAttribute('data-fade-end');
    expect(frame).toHaveAttribute('data-fade-start');
  });
});
