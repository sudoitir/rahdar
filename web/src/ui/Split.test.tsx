import { useState } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../test/render.tsx';
import { DetailHead } from './DetailHead.tsx';
import { Split } from './Split.tsx';
import { DataTable, focusList } from './table/index.ts';

const NAMES = ['orders', 'payments', 'shipments', 'refunds'];

function Queues({
  opened,
  selectable = false,
  dialog = false,
  onFollow,
}: Readonly<{ opened?: string; selectable?: boolean; dialog?: boolean; onFollow?: (name: string) => void }>) {
  const [open, setOpen] = useState(opened);
  const close = () => {
    focusList('Queues');
    setOpen(undefined);
  };
  return (
    <>
      <input aria-label="Filter" />
      {dialog ? <div role="dialog" aria-modal="true" aria-label="Purge" /> : null}
      <Split
        detailLabel="The open queue"
        onClose={close}
        detail={open ? <DetailHead title={open} closeLabel={`Close ${open}`} onClose={close} /> : null}
        list={
          <DataTable
            label="Queues"
            columns={[
              { id: 'name', header: 'Name', accessor: (n: string) => n, kind: 'identifier', priority: 'essential' },
            ]}
            data={NAMES}
            rowKey={(n) => n}
            openKey={open}
            selectable={selectable}
            selected={new Set()}
            onRowClick={setOpen}
            onFollow={(n) => {
              onFollow?.(n);
              setOpen(n);
            }}
            empty={null}
          />
        }
      />
    </>
  );
}

const cell = (name: string) => screen.getByRole('rowheader', { name });
const opened = () => screen.queryByRole('region', { name: 'The open queue' })?.querySelector('h2')?.textContent;

describe('Split', () => {
  it('opens the focused row with Space, takes the pane along with the arrows, and closes it with Escape', async () => {
    const user = userEvent.setup();
    renderWithProviders(<Queues />);
    cell('orders').focus();
    await user.keyboard('{ArrowDown}');
    expect(opened()).toBeUndefined();

    await user.keyboard(' ');
    expect(opened()).toBe('payments');
    await user.keyboard('{ArrowDown}');
    await waitFor(() => expect(opened()).toBe('shipments'));

    await user.keyboard('{Escape}');
    expect(opened()).toBeUndefined();
    expect(cell('shipments')).toHaveFocus();
    await user.keyboard('{ArrowDown}');
    expect(opened()).toBeUndefined();
  });

  it('leaves Space to the selection where rows can be selected', async () => {
    const user = userEvent.setup();
    renderWithProviders(<Queues selectable />);
    cell('orders').focus();
    await user.keyboard(' ');
    expect(opened()).toBeUndefined();
    await user.keyboard('{Enter}');
    expect(opened()).toBe('orders');
  });

  it('does not open every row a held key passes', async () => {
    const onFollow = vi.fn();
    renderWithProviders(<Queues opened="orders" onFollow={onFollow} />);
    cell('orders').focus();
    for (let i = 0; i < 3; i += 1) fireEvent.keyDown(document.activeElement!, { key: 'ArrowDown' });
    await waitFor(() => expect(opened()).toBe('refunds'));
    expect(onFollow.mock.calls).toEqual([['payments'], ['refunds']]);
  });

  it('does not bring the pane back when it is closed while a held key was passing', async () => {
    renderWithProviders(<Queues opened="orders" />);
    cell('orders').focus();
    for (let i = 0; i < 2; i += 1) fireEvent.keyDown(document.activeElement!, { key: 'ArrowDown' });
    fireEvent.keyDown(document.activeElement!, { key: 'Escape' });
    await new Promise((resolve) => setTimeout(resolve, 250));
    expect(opened()).toBeUndefined();
  });

  it('leaves Escape to a field and to a dialog over the page', () => {
    const { unmount } = renderWithProviders(<Queues opened="orders" />);
    fireEvent.keyDown(screen.getByRole('textbox', { name: 'Filter' }), { key: 'Escape' });
    expect(opened()).toBe('orders');
    // From the page itself, where a click on the pane's text leaves the focus.
    fireEvent.keyDown(document.body, { key: 'Escape' });
    expect(opened()).toBeUndefined();
    unmount();

    renderWithProviders(<Queues opened="orders" dialog />);
    fireEvent.keyDown(document.body, { key: 'Escape' });
    expect(opened()).toBe('orders');
  });
});
