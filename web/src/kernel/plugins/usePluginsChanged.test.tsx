import { afterEach, describe, expect, it, vi } from 'vitest';
import { act, screen, waitFor } from '@testing-library/react';
import { Notifications, notifications } from '@mantine/notifications';

import { renderWithProviders } from '../../test/render.tsx';
import type { ManifestView } from '../manifest.ts';
import { setBootState } from './boot.ts';
import { usePluginsChanged } from './usePluginsChanged.tsx';

function Page() {
  usePluginsChanged();
  return <Notifications />;
}

const manifest = (version: string) => ({ version }) as unknown as ManifestView;
const focus = () => act(() => globalThis.dispatchEvent(new Event('focus')));

describe('usePluginsChanged', () => {
  afterEach(() => {
    act(() => notifications.clean());
    setBootState({ plugins: [], failures: new Map() });
    vi.unstubAllGlobals();
  });

  it('offers a reload once when the plugins differ from the ones the page started with', async () => {
    const fetched = vi.fn(async () => Response.json(manifest('2')));
    vi.stubGlobal('fetch', fetched);
    setBootState({ plugins: [], failures: new Map(), manifest: manifest('1') });
    renderWithProviders(<Page />);

    focus();
    expect(await screen.findByRole('status')).toHaveTextContent('Plugins changed');
    expect(screen.getByRole('button', { name: 'Reload' })).toBeEnabled();

    focus();
    expect(fetched).toHaveBeenCalledOnce();
  });

  it('says nothing while they are the same', async () => {
    const fetched = vi.fn(async () => Response.json(manifest('1')));
    vi.stubGlobal('fetch', fetched);
    setBootState({ plugins: [], failures: new Map(), manifest: manifest('1') });
    renderWithProviders(<Page />);

    focus();
    await waitFor(() => expect(fetched).toHaveBeenCalledOnce());
    expect(screen.queryByRole('status')).not.toBeInTheDocument();
  });
});
