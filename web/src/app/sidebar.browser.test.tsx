import { afterAll, beforeAll, beforeEach, describe, expect, it } from 'vitest';
import { page as browserPage } from 'vitest/browser';
import { screen, within } from '@testing-library/react';
import { onlineManager, QueryClient } from '@tanstack/react-query';

import { keys as alertKeys } from '../features/alerting/api.ts';
import { keys as clusterKeys } from '../features/clusters/api.ts';
import { accessKeys, keys as authKeys } from '../kernel/auth/api.ts';
import { manifestKey } from '../kernel/manifest.ts';
import { accessFor } from '../test/accessSummary.ts';
import { renderApp } from '../test/appShell.tsx';
import { settle } from '../test/browser.tsx';
import { manifestView } from '../test/manifest.ts';

/**
 * The sidebar laid out by Chromium at 200% zoom of a 1280 x 800 window (640 x 400 CSS px), where its rail is taller
 * than the window: the open row is brought into view by the list's own scroll, the page's scroll stays where it is,
 * and the list's hidden edge fades.
 */
beforeAll(() => onlineManager.setOnline(false));
afterAll(() => onlineManager.setOnline(true));

function seeded(): QueryClient {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false, staleTime: Infinity, gcTime: Infinity } },
  });
  const grants = [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['*'] }];
  client.setQueryData(authKeys.me, { id: 'u1', username: 'admin', mustChangePassword: false, grants });
  client.setQueryData(accessKeys.of(), accessFor(grants));
  client.setQueryData(manifestKey, manifestView());
  client.setQueryData(alertKeys.firingCounts, []);
  client.setQueryData(clusterKeys.all, []);
  client.setQueryData(clusterKeys.environments, []);
  return client;
}

describe('the sidebar at 200% zoom', () => {
  beforeAll(() => browserPage.viewport(640, 400));
  afterAll(() => browserPage.viewport(1920, 1080));
  beforeEach(() => localStorage.clear());

  it('brings the open row into view by its own scroll, and says the list goes on past its edge', async () => {
    renderApp('/settings', seeded(), 'light');
    const nav = await screen.findByRole('navigation', { name: /estate/i });
    const open = await within(nav).findByRole('link', { current: 'page' });
    const viewport = open.closest<HTMLElement>('[data-scrollarea-viewport], .mantine-ScrollArea-viewport')!;
    await settle(() => `${viewport.scrollTop}:${open.getBoundingClientRect().top}`);

    const list = viewport.getBoundingClientRect();
    const row = open.getBoundingClientRect();
    expect(row.top).toBeGreaterThanOrEqual(list.top);
    expect(row.bottom).toBeLessThanOrEqual(list.bottom);
    expect(window.scrollY).toBe(0);
    expect(viewport.hasAttribute('data-fade-start') || viewport.hasAttribute('data-fade-end')).toBe(true);
  });
});
