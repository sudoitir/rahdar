import { afterAll, beforeAll, beforeEach, describe, expect, it } from 'vitest';
import { page as browserPage } from 'vitest/browser';
import { screen, within } from '@testing-library/react';
import { onlineManager, QueryClient } from '@tanstack/react-query';

import { keys as alertKeys } from '../features/alerting/api.ts';
import { keys as clusterKeys } from '../features/clusters/api.ts';
import { pluginClustersKey } from '../kernel/clusters/pluginClusters.ts';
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
  client.setQueryData(pluginClustersKey, []);
  return client;
}

describe('the sidebar at 200% zoom', () => {
  // Short enough that the estate's rows, each as small as a target may be, do not all fit.
  beforeAll(() => browserPage.viewport(640, 280));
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
    // At the end of the list the browser rounds the scroll to a whole pixel.
    expect(row.bottom).toBeLessThanOrEqual(list.bottom + 0.5);
    expect(window.scrollY).toBe(0);
    expect(viewport.hasAttribute('data-fade-start') || viewport.hasAttribute('data-fade-end')).toBe(true);
  });

  it("keeps the open row clear of the fade at the list's end, so it is never drawn dimmed", async () => {
    // A row near the end, with rows below it, is the one a fade at the list's end reaches.
    const first = renderApp('/settings', seeded(), 'light');
    const listed = await within(await screen.findByRole('navigation', { name: /estate/i })).findAllByRole('link');
    const last = listed.at(-3)!.getAttribute('href')!;
    first.unmount();

    renderApp(last, seeded(), 'light');
    const nav = await screen.findByRole('navigation', { name: /estate/i });
    const open = await within(nav).findByRole('link', { current: 'page' });
    const viewport = open.closest<HTMLElement>('[data-scrollarea-viewport], .mantine-ScrollArea-viewport')!;
    await settle(() => `${viewport.scrollTop}:${open.getBoundingClientRect().top}`);

    const rem = Number.parseFloat(getComputedStyle(document.documentElement).fontSize);
    const list = viewport.getBoundingClientRect();
    const row = open.getBoundingClientRect();
    if (viewport.hasAttribute('data-fade-end')) expect(row.bottom).toBeLessThanOrEqual(list.bottom - 4 * rem);
    if (viewport.hasAttribute('data-fade-start')) expect(row.top).toBeGreaterThanOrEqual(list.top + 1.5 * rem);
  });

  it.each(['light', 'dark'] as const)(
    'is drawn on the sunken surface, as are its sticky headings, in the %s scheme',
    async (scheme) => {
      renderApp('/settings', seeded(), scheme);
      const nav = await screen.findByRole('navigation', { name: /estate/i });
      const navbar = nav.closest<HTMLElement>('#as-navbar')!;
      const paint = (element: HTMLElement, token: string) => {
        const probe = document.createElement('div');
        probe.style.background = `var(${token})`;
        element.append(probe);
        const colour = getComputedStyle(probe).backgroundColor;
        probe.remove();
        return colour;
      };

      // Not the page surface: Mantine's own navbar rule would draw that.
      expect(getComputedStyle(navbar).backgroundColor).toBe(paint(navbar, '--as-surface-sunken'));
      expect(paint(navbar, '--as-surface-sunken')).not.toBe(paint(navbar, '--as-surface'));
      const heading = within(nav).getAllByRole('group')[0].firstElementChild as HTMLElement;
      expect(heading).toHaveAttribute('data-sticky');
      expect(getComputedStyle(heading).backgroundColor).toBe(paint(navbar, '--as-surface-sunken'));
    },
  );
});
