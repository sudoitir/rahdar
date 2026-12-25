import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from 'vitest';
import { page as browserPage } from 'vitest/browser';
import { act, screen } from '@testing-library/react';
import { onlineManager, QueryClient } from '@tanstack/react-query';

import { branding } from '../branding.ts';
import { keys as alertKeys } from '../features/alerting/api.ts';
import { keys as clusterKeys } from '../features/clusters/api.ts';
import { pluginClustersKey } from '../kernel/clusters/pluginClusters.ts';
import { accessKeys, keys as authKeys } from '../kernel/auth/api.ts';
import { setPollingPaused } from '../kernel/api/polling.ts';
import { manifestKey } from '../kernel/manifest.ts';
import { accessFor } from '../test/accessSummary.ts';
import { renderApp } from '../test/appShell.tsx';
import { settle } from '../test/browser.tsx';
import { manifestView } from '../test/manifest.ts';

/**
 * The application header laid out by Chromium, at 100% and at 200% zoom (a 1280 px window zoomed is 640 CSS px):
 * an indicator arriving in the status zone must not move the place zone or the search (ADR-0270). jsdom has no
 * layout to say so.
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
  client.setQueryData(clusterKeys.environments, []);
  client.setQueryData(pluginClustersKey, []);
  return client;
}

/** Where the brand and the search are, as one comparable string. */
function places() {
  const at = (el: Element) => {
    const r = el.getBoundingClientRect();
    return `${r.left.toFixed(1)}:${r.width.toFixed(1)}`;
  };
  return [
    at(screen.getByRole('link', { name: branding.productName })),
    at(screen.getByRole('button', { name: 'Search or jump to…' })),
    // The freshness mark and the controls after it end the zone; an indicator arriving before them moves none of them.
    at(screen.getByRole('group', { name: /^Data / })),
    at(screen.getByRole('button', { name: 'Pause auto-refresh' })),
  ].join('|');
}

describe.each([
  ['at 100% zoom', 1280],
  ['at 200% zoom', 640],
] as const)('the header %s', (_, width) => {
  beforeAll(() => browserPage.viewport(width, 800));
  afterAll(() => browserPage.viewport(1920, 1080));
  beforeEach(() => localStorage.clear());

  it('holds the search still when the switcher has loaded and when a firing count arrives', async () => {
    const client = seeded();
    renderApp('/no-such-page', client, 'light');
    await screen.findByRole('heading', { level: 1, name: 'Page not found' });
    // The clusters are still loading: the switcher is its loading box.
    await settle(places);
    const before = places();

    act(() => client.setQueryData(clusterKeys.all, []));
    await screen.findByRole('button', { name: /Switch cluster/ });
    await settle(places);
    expect(places()).toBe(before);

    act(() => client.setQueryData(alertKeys.firingCounts, [{ clusterId: null, firing: 4 }]));
    const badge = await screen.findByRole('link', { name: '4 alerts firing: open Alerts' });
    await settle(places);

    expect(places()).toBe(before);
    // And the status zone still ends inside the window: nothing was pushed out of it.
    expect(badge.getBoundingClientRect().right).toBeLessThanOrEqual(window.innerWidth);
    expect(document.documentElement.scrollWidth).toBeLessThanOrEqual(window.innerWidth);
  });
});

/** 1024 and 853 are a 1280 px window at 125% and 150% zoom; 833 is the narrowest with the whole name and the search's words. */
describe.each([640, 720, 800, 833, 853, 1024, 1152, 1200, 1280, 1920])('the shell in a window %i px wide', (width) => {
  beforeAll(() => browserPage.viewport(width, 800));
  afterAll(() => browserPage.viewport(1920, 1080));
  beforeEach(() => localStorage.clear());
  afterEach(() => act(() => setPollingPaused(false)));

  async function shell() {
    const client = seeded();
    client.setQueryData(clusterKeys.all, []);
    client.setQueryData(alertKeys.firingCounts, [{ clusterId: null, firing: 14 }]);
    renderApp('/no-such-page', client, 'light');
    await screen.findByRole('heading', { level: 1, name: 'Page not found' });
    await screen.findByRole('link', { name: '14 alerts firing: open Alerts' });
    await settle(places);
  }

  it('draws the brand, the place, the search and the controls whole, one after the other', async () => {
    await shell();
    const brand = screen.getByRole('link', { name: branding.productName });
    const switcher = screen.getByRole('button', { name: /Switch cluster/ });
    const zone = brand.parentElement!.getBoundingClientRect();
    const box = (el: Element) => el.getBoundingClientRect();
    const search = box(screen.getByRole('button', { name: 'Search or jump to…' }));
    const alerts = box(screen.getByRole('link', { name: '14 alerts firing: open Alerts' }));
    const mark = box(screen.getByRole('group', { name: /^Data / }));

    // Narrower than 52rem the mark stands alone, and the brand's box cuts the name off on purpose.
    if (width > 832) expect(box(brand.querySelector('svg')!).right).toBeLessThanOrEqual(box(brand).right);
    expect(box(brand).right).toBeLessThanOrEqual(box(switcher).left);
    // The zone clips what does not fit it, so the switcher is whole only when it ends inside.
    expect(box(switcher).right).toBeLessThanOrEqual(zone.right + 0.5);
    expect(zone.right).toBeLessThanOrEqual(search.left);
    expect(search.right).toBeLessThanOrEqual(alerts.left);
    expect(alerts.right).toBeLessThanOrEqual(mark.left);
    const controls = [...screen.getByRole('banner').querySelectorAll('button')].map((control) => box(control).right);
    expect(Math.max(...controls)).toBeLessThanOrEqual(width);
  });

  it('shows the paused banner whole under the header, and the page does not scroll sideways', async () => {
    await shell();
    act(() => setPollingPaused(true));
    const resume = await screen.findByRole('button', { name: 'Resume' });
    const banner = resume.parentElement!;
    await settle(() => JSON.stringify(banner.getBoundingClientRect()));

    const at = banner.getBoundingClientRect();
    const main = screen.getByRole('main');
    expect(at.top).toBeCloseTo(screen.getByRole('banner').getBoundingClientRect().bottom, 0);
    // Edge to edge: from the sidebar to the window's edge, with its words on the page's own start edge.
    expect(at.left).toBeCloseTo(
      document.querySelector('nav.mantine-AppShell-navbar')!.getBoundingClientRect().right,
      0,
    );
    expect(at.right).toBeCloseTo(main.getBoundingClientRect().right, 0);
    expect(banner.querySelector('svg')!.getBoundingClientRect().left).toBeCloseTo(
      screen.getByRole('heading', { level: 1 }).getBoundingClientRect().left,
      0,
    );
    expect(document.documentElement.scrollWidth).toBeLessThanOrEqual(document.documentElement.clientWidth);
  });
});
