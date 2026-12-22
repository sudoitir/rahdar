import { afterAll, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { page as browserPage, userEvent } from 'vitest/browser';
import { screen, within } from '@testing-library/react';
import { QueryClient } from '@tanstack/react-query';

import { renderApp } from '../../test/appShell.tsx';
import { axeViolations, SCHEMES, settle } from '../../test/browser.tsx';
import { answer } from '../../test/captures/answers.ts';
import { SCREENS } from '../../test/captures/screens.ts';
import { SilentEventSource } from '../../test/captures/stream.ts';

/**
 * The messages of a topic and of a queue laid out by Chromium over the dataset the captures use: what jsdom, which has
 * no layout, cannot say.
 */
let fetched: ReturnType<typeof vi.spyOn>;
beforeAll(() => {
  // A stream that is not answered brings the notice of lost updates after three seconds, which moves the page.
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

const box = (el: Element) => el.getBoundingClientRect();

async function open(which: 'messages' | 'queue', scheme: (typeof SCHEMES)[number] = 'light') {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
  renderApp(SCREENS[which], client, scheme);
  const grid = await screen.findByRole('grid', { name: 'Messages' });
  await within(grid).findAllByRole('rowheader');
  await settle(() => `${box(grid).top}:${box(grid).height}`);
  return grid;
}

describe('the filter of a topic', () => {
  beforeAll(() => browserPage.viewport(1440, 900));

  it('says what it may name without covering the names of the columns or moving the table', async () => {
    const grid = await open('messages');
    // The groups of the topic stand above the table and come with a read of their own.
    await screen.findByRole('link', { name: 'fulfilment' });
    await settle(() => `${box(grid).top}:${box(grid).height}`);
    const before = box(grid);
    const field = screen.getByRole('textbox', { name: 'Filter (SQL WHERE)' });
    await userEvent.click(field);
    const hint = screen.getByText(/^SQL WHERE over key/);
    await settle(() => String(box(hint).top));
    expect(box(hint).width).toBeGreaterThan(100);
    expect(box(hint).bottom).toBeLessThanOrEqual(box(field).top);
    expect(box(hint).top).toBeGreaterThanOrEqual(0);
    expect(box(grid).top).toBe(before.top);
    expect(box(grid).height).toBe(before.height);
  });
});

describe('at 200% zoom', () => {
  beforeAll(() => browserPage.viewport(720, 450));

  it.each([
    ['queue', '137 messages, read from payments-a1'],
    ['messages', '60 newest records, committed only'],
  ] as const)('says the whole of what the %s page lists, on a line of its own', async (which, words) => {
    await open(which);
    const said = await screen.findByText(words);
    for (let el: HTMLElement | null = said; el && el.tagName !== 'MAIN'; el = el.parentElement) {
      const style = getComputedStyle(el);
      if (style.overflowX !== 'visible') expect(el.scrollWidth).toBeLessThanOrEqual(el.clientWidth);
    }
    expect(box(said).top).toBeGreaterThanOrEqual(box(screen.getByRole('heading', { level: 1 })).bottom - 4);
    expect(box(said).right).toBeLessThanOrEqual(window.innerWidth);
  });

  it('leaves the records most of the window: the groups of the topic take less than a quarter of it', async () => {
    await open('messages');
    const groups = screen.getByRole('region', { name: 'Groups on orders' });
    expect(box(groups).height).toBeLessThan(window.innerHeight / 4);
    // The one the page is of is there, and so is the way to the rest.
    expect(within(groups).getByRole('link', { name: 'fulfilment' })).toBeVisible();
    await userEvent.click(within(groups).getByRole('button', { name: '1 more group' }));
    expect(within(groups).getAllByRole('listitem')).toHaveLength(3);
  });
});

describe.each(SCHEMES)('the actions of a queue in %s', (scheme) => {
  beforeAll(() => browserPage.viewport(1440, 900));

  it('are a menu whose destroying items are in the colour of danger, and pass axe', async () => {
    await open('queue', scheme);
    await userEvent.click(screen.getByRole('button', { name: 'Actions' }));
    const menu = await screen.findByRole('menu', { name: 'Actions' });
    await settle(() => `${box(menu).height}:${getComputedStyle(menu).opacity}`);
    const colour = (name: string) =>
      getComputedStyle(within(within(menu).getByRole('menuitem', { name })).getByText(name)).color;
    expect(colour('Purge subscription…')).toBe(colour('Delete by selector…'));
    expect(colour('Purge subscription…')).not.toBe(colour('Transfer…'));
    expect(await axeViolations(menu)).toEqual([]);
  });
});
