import { afterAll, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { page as browserPage } from 'vitest/browser';
import { screen, within } from '@testing-library/react';
import { QueryClient } from '@tanstack/react-query';

import { renderApp } from '../../test/appShell.tsx';
import { settle } from '../../test/browser.tsx';
import { answer } from '../../test/captures/answers.ts';
import { SCREENS } from '../../test/captures/screens.ts';
import { SilentEventSource } from '../../test/captures/stream.ts';

/** The pane beside the list at its narrowest, laid out by Chromium over the dataset the captures use. */
let fetched: ReturnType<typeof vi.spyOn>;
beforeAll(() => {
  vi.stubGlobal('EventSource', SilentEventSource);
  fetched = vi.spyOn(window, 'fetch').mockImplementation((input) => {
    const body = answer(new URL(input instanceof Request ? input.url : String(input), location.origin));
    return Promise.resolve(body === undefined ? new Response(null, { status: 501 }) : Response.json(body));
  });
});
afterAll(async () => {
  fetched.mockRestore();
  vi.unstubAllGlobals();
  await browserPage.viewport(1920, 1080);
});
beforeEach(() => localStorage.clear());

/** Opens the first subscription of the list, whichever way the window shows it. */
async function openPane() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
  renderApp(SCREENS.subscriptions, client, 'light');
  const grid = await screen.findByRole('grid');
  const [first] = await within(grid).findAllByRole('rowheader');
  first!.click();
  const pane = await screen.findByRole('region', { name: 'The open subscription' });
  const nodes = await within(pane).findByRole('table', { name: 'Nodes' });
  await settle(() => `${pane.getBoundingClientRect().width}:${nodes.getBoundingClientRect().height}`);
  return { pane, nodes };
}

describe('the nodes of the open subscription', () => {
  it.each([
    ['a 1280 px window', 1280, 800],
    ['200% zoom', 720, 450],
  ] as const)('fit the pane at %s, every name and every count whole', async (_, width, height) => {
    await browserPage.viewport(width, height);
    const { pane, nodes } = await openPane();
    expect(pane.scrollWidth).toBeLessThanOrEqual(pane.clientWidth);
    const end = pane.getBoundingClientRect().right - Number.parseFloat(getComputedStyle(pane).paddingInlineEnd);
    for (const cell of nodes.querySelectorAll('th, td')) {
      expect(cell.scrollWidth).toBeLessThanOrEqual(cell.clientWidth);
      expect(cell.getBoundingClientRect().right).toBeLessThanOrEqual(end + 0.5);
    }
  });
});
