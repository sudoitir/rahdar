import { afterAll, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { page as browserPage } from 'vitest/browser';
import { screen } from '@testing-library/react';
import { QueryClient } from '@tanstack/react-query';

import { renderApp } from '../../test/appShell.tsx';
import { settle } from '../../test/browser.tsx';
import { answer } from '../../test/captures/answers.ts';
import { SilentEventSource } from '../../test/captures/stream.ts';
import { panelOf } from './ready.ts';

const ID = '01a2a95c-43fc-709d-ae6c-1e4ebb3a06e8';
const BOARD = {
  id: ID,
  name: 'Order flow',
  range: '6h',
  panels: [
    panelOf({ id: 'a', kind: 'FIGURE', title: 'Waiting', width: 1 }),
    panelOf({ id: 'b', kind: 'CHART', title: 'By subscription', splitBy: 'SUBSCRIPTION', width: 3 }),
    panelOf({ id: 'c', kind: 'TOP', title: 'Largest', splitBy: 'SUBSCRIPTION', width: 2 }),
  ],
  audience: 'PRIVATE',
  owner: 'op',
  mine: true,
  updatedAt: '2026-01-01T00:00:00Z',
};

/** Seven subscriptions with names as long as real ones. */
function read(url: URL) {
  const to = Date.parse(url.searchParams.get('to')!);
  const split = url.searchParams.get('splitBy');
  const points = Array.from({ length: 30 }, (_, i) => ({
    ts: new Date(Math.floor(to / 60_000) * 60_000 - (30 - i) * 60_000).toISOString(),
    value: 1_000_000 + i,
  }));
  const one = (i: number) => ({
    cluster: split === 'TOTAL' ? null : { id: 'c1', name: 'eu-west-production-artemis', system: 'artemis' },
    subscription:
      split === 'SUBSCRIPTION'
        ? { name: `fulfilment.orders.warehouse-allocation.requested.v2.${i}`, within: null, id: null }
        : null,
    partial: false,
    points,
    before: null,
  });
  return {
    metric: url.searchParams.get('metric'),
    splitBy: split,
    from: url.searchParams.get('from'),
    to: url.searchParams.get('to'),
    step: 'PT1M',
    series: Array.from({ length: split === 'SUBSCRIPTION' ? 7 : 1 }, (_, i) => one(i)),
    more: 0,
    notReported: [],
    unknownClusters: 0,
  };
}

let fetched: ReturnType<typeof vi.spyOn>;
beforeAll(() => {
  vi.stubGlobal('EventSource', SilentEventSource);
  fetched = vi.spyOn(window, 'fetch').mockImplementation((input) => {
    const url = new URL(input instanceof Request ? input.url : String(input), location.origin);
    const body = url.pathname.endsWith(`/boards/${ID}`)
      ? BOARD
      : url.pathname.endsWith('/metrics/query')
        ? read(url)
        : answer(url);
    return Promise.resolve(body === undefined ? new Response(null, { status: 501 }) : Response.json(body));
  });
});
afterAll(async () => {
  fetched.mockRestore();
  vi.unstubAllGlobals();
  await browserPage.viewport(1920, 1080);
});
beforeEach(() => localStorage.clear());

describe('a board in a window', () => {
  it.each([
    ['1280 px', 1280, 800, 'light', true],
    ['1440 px', 1440, 900, 'dark', true],
    ['200% zoom', 720, 450, 'light', false],
  ] as const)('keeps every panel and its figures inside at %s', async (_, width, height, scheme, beside) => {
    await browserPage.viewport(width, height);
    const client = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
    renderApp(`/boards/${ID}`, client, scheme);
    await screen.findAllByText(/warehouse-allocation.requested.v2.6/);
    const panels = ['Waiting', 'By subscription', 'Largest'].map((name) =>
      screen.getByRole('heading', { name }).closest('li')!,
    );
    await settle(() => panels.map((panel) => panel.getBoundingClientRect().width).join());

    expect(document.documentElement.scrollWidth).toBeLessThanOrEqual(width);
    for (const panel of panels) {
      expect(panel.scrollWidth).toBeLessThanOrEqual(panel.clientWidth);
      const edge = panel.getBoundingClientRect().right;
      expect(edge).toBeLessThanOrEqual(width);
      for (const figure of panel.querySelectorAll('li > :last-child')) {
        expect(figure.getBoundingClientRect().right).toBeLessThanOrEqual(edge);
      }
    }
    const row = panels[2].querySelector('li')!;
    const [name, value] = [row.firstElementChild!, row.querySelector('[class*="value"]')!];
    expect(value.getBoundingClientRect().top).toBeLessThan(name.getBoundingClientRect().bottom);
    const [first, second] = panels.map((panel) => panel.getBoundingClientRect().top);
    expect(first === second).toBe(beside);
  });
});
