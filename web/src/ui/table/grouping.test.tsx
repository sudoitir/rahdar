import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Menu } from '@mantine/core';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { renderWithProviders } from '../../test/render.tsx';
import type { Column } from './columns.ts';
import { DataTable, type GridVariantProps } from './DataTable.tsx';
import { groupRows } from './grouping.ts';
import { orderColumns, parseTableState, pinColumns, withGroup, withPinned, withVisibility } from './tableState.ts';

interface Row {
  name: string;
  cluster: string;
  depth: number;
}

const ROWS: Row[] = [
  { name: 'orders', cluster: 'north', depth: 9 },
  { name: 'bills', cluster: 'south', depth: 5 },
  { name: 'stock', cluster: 'north', depth: 3 },
  { name: 'loose', cluster: '', depth: 1 },
];
const COLUMNS: Column<Row>[] = [
  { id: 'name', header: 'Name', accessor: (r) => r.name, kind: 'identifier', priority: 'essential' },
  { id: 'depth', header: 'Depth', accessor: (r) => r.depth, kind: 'number', priority: 'high' },
  {
    id: 'cluster',
    header: 'Cluster',
    accessor: (r) => r.cluster,
    kind: 'identifier',
    priority: 'high',
    groupable: true,
  },
];

const show = (props: Partial<GridVariantProps<Row>> = {}) =>
  renderWithProviders(
    <DataTable
      label="Queues"
      storageKey="q"
      columns={COLUMNS}
      data={ROWS}
      rowKey={(r) => r.name}
      empty={<p>None</p>}
      {...props}
    />,
  );
const names = () => screen.getAllByRole('rowheader').map((cell) => cell.textContent);
const headers = () => screen.getAllByRole('columnheader').map((cell) => cell.textContent);
const parts = () => screen.getAllByRole('row').flatMap((row) => row.dataset.divider ?? []);
const stored = () => JSON.parse(localStorage.getItem('as.table.q') ?? 'null');

afterEach(() => localStorage.clear());

describe('groupRows', () => {
  it('keeps equal values together, groups and rows in the order they came', () => {
    const { rows, dividers } = groupRows(ROWS, COLUMNS[2], false);
    expect(rows.map((r) => r.name)).toEqual(['orders', 'stock', 'bills', 'loose']);
    expect([...dividers]).toEqual([
      [0, 'north · 2'],
      [2, 'south · 1'],
      [3, 'No cluster · 1'],
    ]);
  });

  it('says that a count is of this page when the list goes on', () => {
    expect(groupRows(ROWS, COLUMNS[2], true).dividers.get(0)).toBe('north · 2 on this page');
  });
});

describe('pinned columns and the group in a stored state', () => {
  const empty = parseTableState(null);

  it('are read back, and are absent when there are none', () => {
    const state = withGroup(withPinned(empty, 'cluster', true), 'cluster');
    expect(parseTableState(JSON.stringify(state))).toEqual(state);
    expect(withGroup(withPinned(state, 'cluster', false), undefined)).toEqual(empty);
    expect(parseTableState(JSON.stringify({ ...empty, pinned: 3, group: {} }))).toEqual(empty);
  });

  it('pinning shows a hidden column, and hiding a pinned one unpins it', () => {
    const pinned = withPinned(withVisibility(empty, 'cluster', false), 'cluster', true);
    expect(pinned.hidden).toEqual([]);
    expect(withVisibility(pinned, 'cluster', false).pinned).toBeUndefined();
  });

  it('pinned columns follow the first in the order the viewer gave', () => {
    const ids = (order: string[], pins: string[]) => pinColumns(orderColumns(COLUMNS, order), pins).map((c) => c.id);
    expect(ids([], ['cluster'])).toEqual(['name', 'cluster', 'depth']);
    expect(ids(['cluster', 'depth'], ['depth', 'name'])).toEqual(['name', 'depth', 'cluster']);
  });
});

describe('DataTable', () => {
  it('groups the rows by a column from the Columns control, and back', async () => {
    const user = userEvent.setup();
    show();
    await user.click(screen.getByRole('button', { name: 'Columns' }));
    await user.selectOptions(await screen.findByRole('combobox', { name: 'Group rows by' }), 'Cluster');
    expect(names()).toEqual(['orders', 'stock', 'bills', 'loose']);
    expect(parts()).toEqual(['north · 2', 'south · 1', 'No cluster · 1']);
    expect(stored()).toMatchObject({ group: 'cluster' });
    expect(await screen.findByText('Grouped by Cluster')).toBeInTheDocument();
    await user.selectOptions(screen.getByRole('combobox', { name: 'Group rows by' }), 'Nothing');
    expect(names()).toEqual(['orders', 'bills', 'stock', 'loose']);
    expect(parts()).toEqual([]);
  });

  it("sets a page's own parts aside while the rows are grouped", () => {
    localStorage.setItem('as.table.q', JSON.stringify({ v: 1, group: 'cluster' }));
    show({ divider: (r) => (r.name === 'bills' ? 'Others' : undefined) });
    expect(parts()).not.toContain('Others');
  });

  it('ignores a stored group the table does not offer', () => {
    localStorage.setItem('as.table.q', JSON.stringify({ v: 1, group: 'depth' }));
    show();
    expect(names()).toEqual(['orders', 'bills', 'stock', 'loose']);
  });

  it('pins a column beside the first one with the keyboard', async () => {
    const user = userEvent.setup();
    show();
    await user.click(screen.getByRole('button', { name: 'Columns' }));
    const pin = await screen.findByRole('button', { name: 'Pin Cluster' });
    pin.focus();
    await user.keyboard('{Enter}');
    expect(headers()).toEqual(['Name', 'Cluster', 'Depth']);
    expect(screen.getByRole('button', { name: 'Pin Cluster' })).toHaveAttribute('aria-pressed', 'true');
    expect(screen.queryByRole('button', { name: 'Pin Name' })).not.toBeInTheDocument();
    // It is the only pinned one: it has nowhere to move to.
    expect(screen.getByRole('button', { name: 'Move Cluster earlier' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Move Cluster later' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Move Depth earlier' })).toBeDisabled();
  });

  describe('filtering by the value of a cell', () => {
    const cellOf = (row: string, text: string) =>
      within(screen.getByRole('rowheader', { name: row }).closest('[role="row"]') as HTMLElement).getByText(text);
    const cellFilters: GridVariantProps<Row>['cellFilters'] = {};
    const apply = vi.fn();
    cellFilters.cluster = (r: Row) => (r.cluster ? { label: r.cluster, apply: () => apply(r.cluster) } : undefined);

    it('leads the menu of the cell under the pointer', async () => {
      const user = userEvent.setup();
      show({ cellFilters, rowMenu: { label: (r) => r.name, render: () => <Menu.Item>Purge</Menu.Item> } });
      fireEvent.contextMenu(cellOf('orders', 'north'));
      const items = await screen.findAllByRole('menuitem');
      expect(items.map((item) => item.textContent)).toEqual(['Show only north', 'Purge']);
      await user.click(items[0]);
      expect(apply).toHaveBeenCalledWith('north');
      await waitFor(() => expect(screen.queryByRole('menu')).not.toBeInTheDocument());
      fireEvent.contextMenu(cellOf('orders', '9'));
      expect((await screen.findAllByRole('menuitem')).map((item) => item.textContent)).toEqual(['Purge']);
    });

    it('works from the keyboard in a list without a row menu, and only where there is a filter', async () => {
      const user = userEvent.setup();
      show({ cellFilters: { cluster: (r) => ({ ...cellFilters.cluster!(r)!, loose: true }) } });
      await user.tab();
      await user.tab();
      await user.keyboard('{Shift>}{F10}{/Shift}');
      expect(screen.queryByRole('menuitem')).not.toBeInTheDocument();
      await user.keyboard('{End}{Shift>}{F10}{/Shift}');
      const item = await screen.findByRole('menuitem', { name: 'Filter by north' });
      await waitFor(() => expect(item).toHaveFocus());
      await user.keyboard('{Enter}');
      expect(apply).toHaveBeenCalledWith('north');
      await waitFor(() => expect(screen.getByRole('grid')).toContainElement(document.activeElement as HTMLElement));
    });
  });
});
