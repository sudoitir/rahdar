import { QueryClient } from '@tanstack/react-query';
import { screen, within } from '@testing-library/react';
import { page } from 'vitest/browser';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';

import { renderApp } from '../test/appShell.tsx';
import { axeViolations, SCHEMES, settle, type Scheme } from '../test/browser.tsx';
import { answer } from '../test/captures/answers.ts';
import { NOW_ISO, SCREENS } from '../test/captures/screens.ts';

/** The Dashboard and a cluster's overview over the captured estate, for what only their layout decides. */

const WIDE = 1440;
/** A window of 1440 px at 200% zoom. */
const ZOOMED = 720;

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'], now: Date.parse(NOW_ISO) });
  vi.stubGlobal('fetch', (input: RequestInfo | URL) => {
    const body = answer(new URL(input instanceof Request ? input.url : String(input), location.origin));
    return Promise.resolve(body === undefined ? new Response(null, { status: 501 }) : Response.json(body));
  });
  vi.stubGlobal(
    'EventSource',
    class extends EventTarget {
      close() {}
    },
  );
});
afterEach(async () => {
  vi.unstubAllGlobals();
  vi.useRealTimers();
  await page.viewport(1920, 1080);
});

/** Answers with other names in place of the captured ones: how long they are decides what a layout does with them. */
function renamed(names: Record<string, string>) {
  vi.stubGlobal('fetch', (input: RequestInfo | URL) => {
    const body = answer(new URL(input instanceof Request ? input.url : String(input), location.origin));
    let text = JSON.stringify(body);
    for (const [from, to] of Object.entries(names)) text = text.replaceAll(from, to);
    return Promise.resolve(new Response(text, { headers: { 'Content-Type': 'application/json' } }));
  });
}

async function open(at: 'dashboard' | 'overview', width: number, scheme: Scheme = 'light') {
  await page.viewport(width, 900);
  const client = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
  renderApp(SCREENS[at], client, scheme);
  await screen.findByRole('heading', { name: 'Also waiting' }, { timeout: 15_000 });
  await screen.findAllByRole('img', { name: /waiting/ });
  const main = screen.getByRole('main');
  await settle(() => `${main.innerText}${main.scrollHeight}`);
  return main;
}

const box = (el: Element) => el.getBoundingClientRect();
const rowOf = (name: string) => screen.getAllByRole('link', { name })[0].closest('li')!;
/** The texts of a row that a viewer sees: drawn, inside the window and not cut. */
const seen = (row: Element) =>
  [...row.querySelectorAll<HTMLElement>('span, a')]
    // A name that can shorten in its middle is drawn in two parts: it is seen when its start is not clipped.
    .map((el) =>
      el.matches('[data-whole]') ? { el: el.parentElement!, words: el.textContent } : { el, words: el.innerText },
    )
    .filter(
      ({ el }) => el.checkVisibility() && el.scrollWidth <= el.clientWidth + 1 && !el.querySelector('[data-clipped]'),
    )
    .filter(({ el }) => box(el).right <= window.innerWidth)
    .map(({ words }) => words.trim());

it('keeps the cluster and both rates of every row at 200% zoom', async () => {
  const main = await open('dashboard', ZOOMED);

  expect(seen(rowOf('DLQ'))).toEqual(
    expect.arrayContaining(['eu-west-artemis', '0.3', '0', '137', 'New dead letters']),
  );
  const cluster = within(screen.getByRole('region', { name: 'Clusters' })).getByRole('link', {
    name: 'eu-west-artemis',
  });
  const words = seen(cluster.closest('li')!).map((t) => t.replaceAll('\u00a0', ' '));
  expect(words).toEqual(expect.arrayContaining(['ActiveMQ Artemis', '≥ 761.5', '≥ 633.8', '5 of 6 answer']));
  // What else waits says on which cluster, and what it reads.
  expect(seen(rowOf('sessions'))).toEqual(expect.arrayContaining(['us-east-kafka', ', on page-views']));
  expect(main.scrollWidth).toBeLessThanOrEqual(main.clientWidth);
});

it.each([WIDE, ZOOMED])(
  'stands the state of the lead in the column of the states under it, at %i px',
  async (width) => {
    await open('dashboard', width);
    const lead = screen.getByRole('region', { name: 'ledger.postings' });
    const start = (words: string, inside: HTMLElement) => {
      const range = document.createRange();
      range.selectNodeContents(within(inside).getByText(words));
      return Math.round(range.getBoundingClientRect().left);
    };
    const column = start('State', lead);
    expect(start('Growing 143/s', lead)).toBe(column);
    expect(start('New dead letters', rowOf('DLQ'))).toBe(column);
  },
);

it('names the subscription in trouble once over the lanes of the nodes, and leaves no gap above the other figures', async () => {
  await open('overview', WIDE);
  const nodes = screen.getByRole('list', { name: 'Nodes' });
  const lanes = [...nodes.querySelectorAll('svg text')].map((t) => t.textContent.trim());
  expect(lanes).toEqual(['15,460', '23,915', '21,843']);
  expect(
    [...document.querySelectorAll('svg text')].filter((t) => t.textContent.includes('ledger.postings')),
  ).toHaveLength(1);

  const inFlight = screen.getByText('in flight').closest('dl')!;
  expect(box(inFlight).top - box(nodes).bottom).toBeLessThan(16);
});

it('writes every name of a node whole, without the port they share, and clear of the lane', async () => {
  renamed({
    'artemis-a1': 'artemis-primary:61616',
    'artemis-a2': 'artemis-primary-backup:61616',
    'artemis-b1': 'artemis-secondary:61616',
    'artemis-b2': 'artemis-secondary-backup:61616',
    'artemis-c1': 'artemis-tertiary:61616',
    'artemis-c2': 'artemis-tertiary-backup:61616',
  });
  await open('overview', WIDE);
  const nodes = screen.getByRole('list', { name: 'Nodes' });
  const link = within(nodes).getByRole('link', { name: 'artemis-secondary-backup:61616' });
  expect(link.innerText).toBe('artemis-secondary-backup');
  const node = link.parentElement!;
  const lane = node.closest('li')!.querySelector('svg[role="img"]')!;
  const range = document.createRange();
  range.selectNodeContents(node);
  expect(node.innerText).toContain('no answer');
  // Nothing is cut: every line of it is inside its box, and that ends before the lane.
  for (const line of range.getClientRects()) expect(line.right).toBeLessThanOrEqual(box(lane).left - 8);
  for (let el: HTMLElement | null = link; el && el !== nodes; el = el.parentElement) {
    expect(getComputedStyle(el).overflow).toBe('visible');
  }
});

it.each([
  ['overview', WIDE],
  ['overview', 1280],
  ['dashboard', WIDE],
  ['dashboard', 1280],
] as const)('says beside a name a useful part of where it is, or nothing: %s at %i px', async (at, width) => {
  renamed({ '"destination":"artemis.address/': '"destination":"artemis.address/ORDERS.events.' });
  const main = await open(at, width);
  const beside = [...main.querySelectorAll<HTMLElement>('li a ~ span span[style*="ch"]')];
  expect(beside.length).toBeGreaterThan(0);
  for (const el of beside) {
    const line = box(el.parentElement!);
    const drawn = box(el).top < line.bottom - 2;
    const enough = Math.min(el.scrollWidth, 40);
    if (drawn) expect(Math.min(box(el).right, line.right) - box(el).left).toBeGreaterThanOrEqual(enough);
    // Wherever it is not drawn whole, the line still says it.
    expect(el.closest<HTMLElement>('[title]')!.title).toContain(el.textContent);
  }
});

it('draws the sign of a figure that is not exact lighter and smaller than the figure', async () => {
  await open('overview', WIDE);
  const signs = screen.getAllByText('≥');
  expect(signs.length).toBeGreaterThan(3);
  for (const sign of signs) {
    const [own, figure] = [getComputedStyle(sign), getComputedStyle(sign.parentElement!)];
    expect(Number.parseFloat(own.fontSize)).toBeLessThan(Number.parseFloat(figure.fontSize));
    expect(Number(own.fontWeight)).toBeLessThan(Number(figure.fontWeight));
  }
});

it.each(SCHEMES.flatMap((scheme) => (['dashboard', 'overview'] as const).map((at) => [at, scheme] as const)))(
  'passes axe: %s, %s, wide and zoomed',
  async (at, scheme) => {
    const main = await open(at, WIDE, scheme);
    expect(await axeViolations(main)).toEqual([]);
    await page.viewport(ZOOMED, 900);
    await settle(() => String(main.scrollHeight));
    expect(await axeViolations(main)).toEqual([]);
  },
);
