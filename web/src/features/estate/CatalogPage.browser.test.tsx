import { afterAll, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { page as browserPage } from 'vitest/browser';
import { screen, within } from '@testing-library/react';
import { QueryClient } from '@tanstack/react-query';

import { renderApp } from '../../test/appShell.tsx';
import { settle } from '../../test/browser.tsx';
import { answer } from '../../test/captures/answers.ts';
import { SilentEventSource } from '../../test/captures/stream.ts';
import { catalogPage, ESTATE, ORDERS } from './catalogFixtures.ts';

let fetched: ReturnType<typeof vi.spyOn>;
beforeAll(() => {
  vi.stubGlobal('EventSource', SilentEventSource);
  fetched = vi.spyOn(window, 'fetch').mockImplementation((input) => {
    const url = new URL(input instanceof Request ? input.url : String(input), location.origin);
    const body = url.pathname.endsWith('/estate/catalog') ? catalogPage(ESTATE) : answer(url);
    return Promise.resolve(body === undefined ? new Response(null, { status: 501 }) : Response.json(body));
  });
});
afterAll(async () => {
  fetched.mockRestore();
  vi.unstubAllGlobals();
  await browserPage.viewport(1920, 1080);
});
beforeEach(() => localStorage.clear());

const openRow = `/catalog?open=${encodeURIComponent(`${ORDERS.cluster.id}:${ORDERS.id}`)}`;

async function show(path: string, scheme: 'light' | 'dark') {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
  renderApp(path, client, scheme);
  const grid = await screen.findByRole('grid', { name: 'Catalog' });
  await within(grid).findByText('inventory.stock-levels');
  await settle(() => String(grid.getBoundingClientRect().width));
  return grid;
}

describe('the Catalog in a window', () => {
  it.each([
    ['1280 px', 1280, 800, 'light'],
    ['1440 px', 1440, 900, 'dark'],
    ['200% zoom', 720, 450, 'light'],
  ] as const)('keeps every column it shows inside the list at %s', async (_, width, height, scheme) => {
    await browserPage.viewport(width, height);
    const grid = await show('/catalog', scheme);
    expect(grid.scrollWidth).toBeLessThanOrEqual(grid.clientWidth + 1);
    expect(within(grid).getByRole('columnheader', { name: /Name/ })).toBeVisible();
    expect(within(grid).getByRole('columnheader', { name: /Cluster/ })).toBeVisible();
  });

  it('shows the open row beside the list without cutting its words', async () => {
    await browserPage.viewport(1280, 800);
    await show(openRow, 'light');
    const pane = await screen.findByRole('region', { name: 'The open resource' });
    expect(within(pane).getByText(ORDERS.description.text!)).toBeVisible();
    expect(pane.scrollWidth).toBeLessThanOrEqual(pane.clientWidth);
  });
});
