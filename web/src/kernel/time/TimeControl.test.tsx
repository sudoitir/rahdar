import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { renderWithProviders } from '../../test/render.tsx';
import { TimeControl } from './TimeControl.tsx';
import { setDisplayZone } from './timezone.ts';
import type { ShownWindow } from './useTimeWindow.ts';

const from = '2026-11-20T14:00:00.000Z';
const to = '2026-11-20T14:20:00.000Z';

function show(over: Partial<ShownWindow> = {}, props: { exact?: boolean; anyTime?: boolean } = {}) {
  const choose = vi.fn();
  const shown: ShownWindow = { window: { from, to }, from, to, live: false, choose, ...over };
  renderWithProviders(<TimeControl shown={shown} {...props} />);
  return { choose, user: userEvent.setup() };
}

beforeEach(() => setDisplayZone('UTC'));

describe('TimeControl', () => {
  it('chooses a range', async () => {
    const { choose, user } = show();
    await user.click(screen.getByRole('button', { name: '2026-11-20 14:00 to 14:20' }));
    await user.click(await screen.findByRole('button', { name: 'Last 6 hours' }));
    expect(choose).toHaveBeenCalledWith({ range: '6h' });
  });

  it('starts from the times on screen and applies the edit with Enter', async () => {
    const { choose, user } = show();
    await user.click(screen.getByRole('button', { name: /14:00 to 14:20/ }));
    const start = await screen.findByRole('textbox', { name: 'From' });
    expect(start).toHaveValue('2026-11-20 14:00');
    await user.clear(start);
    await user.type(start, '2026-11-20 14:10{Enter}');
    expect(choose).toHaveBeenCalledWith({ from: '2026-11-20T14:10:00.000Z', to });
  });

  it('says what is wrong beside the field, and applies nothing', async () => {
    const { choose, user } = show();
    await user.click(screen.getByRole('button', { name: /14:00 to 14:20/ }));
    const end = await screen.findByRole('textbox', { name: 'To' });
    await user.clear(end);
    await user.type(end, 'soon{Enter}');
    expect(await screen.findByText('Write it like 2026-12-24 14:00')).toBeInTheDocument();
    await waitFor(() => expect(end).toHaveFocus());
    await user.clear(end);
    await user.type(end, '2026-11-20 13:00{Enter}');
    expect(await screen.findByText('The end must come after the start')).toBeInTheDocument();
    expect(choose).not.toHaveBeenCalled();
  });

  it('steps to the window before and after, as wide as this one', async () => {
    const { choose, user } = show();
    await user.click(screen.getByRole('button', { name: 'Earlier' }));
    expect(choose).toHaveBeenLastCalledWith({ from: '2026-11-20T13:40:00.000Z', to: from });
    await user.click(screen.getByRole('button', { name: 'Later' }));
    expect(choose).toHaveBeenLastCalledWith({ from: to, to: '2026-11-20T14:40:00.000Z' });
  });

  it('has nothing to step from at any time, and starts the times as the last hour', async () => {
    const { user } = show({ window: undefined, from: undefined, to: undefined }, { anyTime: true });
    expect(screen.queryByRole('button', { name: 'Earlier' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Any time' }));
    expect(await screen.findByRole('textbox', { name: 'From' })).not.toHaveValue('');
    expect(screen.getByText('UTC')).toBeInTheDocument();
  });

  it('has nothing later than the present', () => {
    show({ window: { range: '1h' }, live: true });
    expect(screen.getByRole('button', { name: 'Later' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Earlier' })).toBeEnabled();
  });

  it('offers any time to a list, and only the ranges to a page without exact times', async () => {
    const { choose, user } = show({ window: { range: '1h' }, live: true }, { exact: false, anyTime: true });
    expect(screen.queryByRole('button', { name: 'Earlier' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Last hour' }));
    const panel = await screen.findByRole('dialog');
    expect(within(panel).queryByRole('textbox')).not.toBeInTheDocument();
    await user.click(within(panel).getByRole('button', { name: 'Any time' }));
    expect(choose).toHaveBeenCalledWith(undefined);
  });
});
