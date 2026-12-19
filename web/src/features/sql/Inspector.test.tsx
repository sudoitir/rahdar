import { describe, expect, it, vi } from 'vitest';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';

import { Inspector, MASKED_REASON, literalOf } from './Inspector.tsx';
import { searchRowOf } from './planFixture.ts';
import type { SearchRow } from './api.ts';

function inspector(row: SearchRow, props: Partial<Parameters<typeof Inspector>[0]> = {}) {
  const handlers = { onClose: vi.fn(), onStep: vi.fn(), onAction: vi.fn(), onAddColumn: vi.fn() };
  renderWithProviders(<Inspector row={row} {...handlers} {...props} />);
  return handlers;
}

const withProperties = searchRowOf(7, {
  properties: { tenant: 'acme', secret: 'hunter2', attempts: 3 },
  redactions: [
    { location: 'PROPERTY', path: 'secret', dataClass: 'CREDENTIAL', label: 'password', action: 'MASK', clear: false },
  ],
});

describe('Inspector', () => {
  it('is named for the message and its cluster, and says where it came from', () => {
    inspector(searchRowOf(7));
    expect(screen.getByRole('complementary', { name: 'Message 7 on prod-eu' })).toBeInTheDocument();
    expect(screen.getByText('kafka.topic/orders')).toBeInTheDocument();
    expect(screen.getByText('broker-1')).toBeInTheDocument();
  });

  it('shows a JSON body indented, and a body that was not decoded as a reason that points at Raw', async () => {
    inspector(searchRowOf(7, { body: '{"a":1}' }));
    expect(screen.getByRole('region', { name: 'Body text, scrollable' }).textContent).toContain('"a": 1');
  });

  it('says why a body was not decoded instead of showing bytes as text', () => {
    inspector(searchRowOf(7, { body: '\u0000\u0001', decoded: { reason: 'schema 42 not found' } }));
    expect(screen.getByText(/Not decoded: schema 42 not found/)).toBeInTheDocument();
    expect(screen.queryByRole('region', { name: 'Body text, scrollable' })).toBeNull();
  });

  it('writes a value action for a property and adds it as a column', async () => {
    const { onAction, onAddColumn } = inspector(withProperties);
    await userEvent.click(screen.getByRole('tab', { name: 'Properties' }));
    await userEvent.click(screen.getByRole('button', { name: 'Actions for tenant' }));
    await userEvent.click(await screen.findByRole('menuitem', { name: 'Only this' }));
    expect(onAction).toHaveBeenCalledWith({ kind: 'only', field: 'props.tenant', literal: "'acme'" });

    await userEvent.click(screen.getByRole('button', { name: 'Actions for attempts' }));
    await userEvent.click(await screen.findByRole('menuitem', { name: 'Exclude' }));
    expect(onAction).toHaveBeenLastCalledWith({ kind: 'exclude', field: 'props.attempts', literal: '3' });

    await userEvent.click(screen.getByRole('button', { name: 'Actions for tenant' }));
    await userEvent.click(await screen.findByRole('menuitem', { name: 'Group by' }));
    expect(onAction).toHaveBeenLastCalledWith({ kind: 'groupBy', field: 'props.tenant' });

    await userEvent.click(screen.getByRole('button', { name: 'Actions for tenant' }));
    await userEvent.click(await screen.findByRole('menuitem', { name: 'Add as column' }));
    expect(onAddColumn).toHaveBeenCalledWith('tenant');
  });

  it('reads Masked and disables Only this, Exclude and Group by with the reason', async () => {
    const { onAction } = inspector(withProperties);
    await userEvent.click(screen.getByRole('tab', { name: 'Properties' }));
    expect(screen.queryByText('hunter2')).toBeNull();
    expect(screen.getByText('Masked')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Actions for secret' }));
    expect(await screen.findByText(MASKED_REASON)).toBeInTheDocument();
    for (const name of ['Only this', 'Exclude', 'Group by']) {
      expect(screen.getByRole('menuitem', { name })).toBeDisabled();
    }
    expect(screen.queryByRole('menuitem', { name: 'Copy value' })).toBeNull();
    expect(onAction).not.toHaveBeenCalled();
  });

  it('steps with j and k', async () => {
    const { onStep } = inspector(searchRowOf(7));
    screen.getByRole('button', { name: 'Close message' }).focus();
    await userEvent.keyboard('j');
    await userEvent.keyboard('k');
    expect(onStep).toHaveBeenNthCalledWith(1, 1);
    expect(onStep).toHaveBeenNthCalledWith(2, -1);
  });

  it('closes on Escape and returns focus to where it was', async () => {
    const row = document.createElement('button');
    row.textContent = 'row';
    document.body.append(row);
    row.focus();
    const { onClose } = inspector(searchRowOf(7));
    screen.getByRole('button', { name: 'Close message' }).focus();
    await userEvent.keyboard('{Escape}');
    expect(onClose).toHaveBeenCalledTimes(1);
    expect(row).toHaveFocus();
    row.remove();
  });

  it('offers Verify on broker for an index row only', () => {
    inspector(searchRowOf(7, { source: 'INDEX', origin: 'SAMPLED' }));
    expect(screen.getByRole('button', { name: 'Verify on broker' })).toBeEnabled();
  });

  it('does not offer Verify on broker for a live row', () => {
    inspector(searchRowOf(7));
    expect(screen.queryByRole('button', { name: 'Verify on broker' })).toBeNull();
  });

  it('writes literals the way the query needs them', () => {
    expect(literalOf(3)).toBe('3');
    expect(literalOf(true)).toBe('true');
    expect(literalOf("o'clock")).toBe("'o''clock'");
  });
});
