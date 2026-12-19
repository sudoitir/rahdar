import { afterAll, beforeAll, beforeEach, describe, expect, it } from 'vitest';
import { page as browserPage } from 'vitest/browser';
import { act, screen } from '@testing-library/react';
import { onlineManager, QueryClient } from '@tanstack/react-query';

import { branding } from '../branding.ts';
import { keys as alertKeys } from '../features/alerting/api.ts';
import { keys as clusterKeys } from '../features/clusters/api.ts';
import { accessKeys, keys as authKeys } from '../kernel/auth/api.ts';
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
    const badge = await screen.findByRole('link', { name: '4 firing: open Alerts' });
    await settle(places);

    expect(places()).toBe(before);
    // And the status zone still ends inside the window: nothing was pushed out of it.
    expect(badge.getBoundingClientRect().right).toBeLessThanOrEqual(window.innerWidth);
    expect(document.documentElement.scrollWidth).toBeLessThanOrEqual(window.innerWidth);
  });
});
