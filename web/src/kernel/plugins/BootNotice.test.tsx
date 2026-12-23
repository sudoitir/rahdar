import { afterEach, describe, expect, it, vi } from 'vitest';
import { act, screen } from '@testing-library/react';
import { Notifications, notifications } from '@mantine/notifications';

import { renderWithProviders } from '../../test/render.tsx';
import { setBootState } from './boot.ts';
import { BootNotice } from './BootNotice.tsx';

function mount() {
  return renderWithProviders(
    <>
      <Notifications />
      <BootNotice />
    </>,
  );
}

describe('BootNotice', () => {
  afterEach(() => {
    act(() => notifications.clean());
    setBootState({ plugins: [], failures: new Map() });
    vi.useRealTimers();
  });

  it('says nothing when everything loaded', () => {
    mount();
    expect(screen.queryByRole('status')).not.toBeInTheDocument();
  });

  it('says why no plugin loaded, and stays until dismissed', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    setBootState({ plugins: [], failures: new Map(), manifestError: 'the server answered 503' });
    mount();
    expect(await screen.findByRole('status')).toHaveTextContent('Started without plugins');
    await act(async () => {
      await vi.advanceTimersByTimeAsync(120_000);
    });
    expect(screen.getByRole('status')).toHaveTextContent('the server answered 503');
  });

  it.each([
    [['ledger'], 'A plugin could not show its screens'],
    [['ledger', 'notes'], '2 plugins could not show their screens'],
  ])('names the plugins that failed: %j', async (ids, title) => {
    setBootState({ plugins: [], failures: new Map(ids.map((id) => [id, 'slow'])) });
    mount();
    const toast = await screen.findByRole('status');
    expect(toast).toHaveTextContent(title);
    expect(toast).toHaveTextContent(ids.join(', '));
  });
});
