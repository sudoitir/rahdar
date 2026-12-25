import { QueryClient } from '@tanstack/react-query';
import { screen, waitFor, within } from '@testing-library/react';
import { page } from 'vitest/browser';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import type { components } from '../kernel/api/schema.d.ts';
import { renderApp } from '../test/appShell.tsx';
import { axeViolations, settle } from '../test/browser.tsx';
import { answer } from '../test/captures/answers.ts';
import { approvalsAnswer } from '../test/captures/approvals.ts';
import { destinationsAnswer } from '../test/captures/destinations.ts';
import { holdsAnswer } from '../test/captures/holds.ts';
import { integrityAnswer } from '../test/captures/integrity.ts';
import { CLUSTER_IDS, NOW_ISO, SCREENS, type ScreenName } from '../test/captures/screens.ts';

type Schemas = components['schemas'];

/** The pages below Administration use the page from edge to edge, whatever its width, beside the list of sections. */

const WIDTHS = [1440, 1920, 2560] as const;

/** Each page with the section it belongs to and whether a panel stands beside its main column. */
const PAGES: readonly [ScreenName, string, boolean][] = [
  ['destinations-syslog', 'Destinations', true],
  ['destinations-webhook', 'Destinations', true],
  ['destinations-splunk', 'Destinations', true],
  ['destinations-elastic', 'Destinations', true],
  ['destinations-edit', 'Destinations', true],
  ['destinations-one', 'Destinations', true],
  ['holds-new', 'Legal holds', true],
  ['holds-one', 'Legal holds', true],
  ['approvals-new', 'Approvals', true],
  ['approvals-edit', 'Approvals', true],
  ['approvals-policy', 'Approvals', false],
  ['approvals-import', 'Approvals', false],
];

const TEAM = 't-orders';
const TEAM_VIEW: Schemas['TeamView'] = {
  id: TEAM,
  name: 'Orders',
  createdAt: NOW_ISO,
  patterns: [{ id: 'p1', clusterId: CLUSTER_IDS['eu-west-artemis'], kind: 'SUBSCRIPTION', pattern: 'orders.#' }],
  members: [],
  sharesOut: [],
  sharesIn: [],
};

/** The state of the audit chain, by its name in `integrity.ts`. */
let integrity = '';

beforeEach(() => {
  integrity = '';
  vi.useFakeTimers({ toFake: ['Date'], now: Date.parse(NOW_ISO) });
  vi.stubGlobal('fetch', (input: RequestInfo | URL, init?: RequestInit) => {
    const url = new URL(input instanceof Request ? input.url : String(input), location.origin);
    const body = answerTo((init?.method ?? 'GET').toUpperCase(), url, init?.body);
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

/** Each family of pages has a dataset of its own; the rest comes from the estate. */
function answerTo(method: string, url: URL, sent: unknown): unknown {
  if (method === 'GET' && url.pathname === `/api/v1/teams/${TEAM}`) return TEAM_VIEW;
  if (url.pathname.startsWith('/api/v1/audit-chain')) {
    const chain = integrityAnswer(integrity, method, url);
    if (chain !== undefined) return chain;
  }
  const own =
    approvalsAnswer('', method, url, sent) ?? holdsAnswer('', method, url) ?? destinationsAnswer('', method, url);
  return own ?? (method === 'GET' ? answer(url) : undefined);
}

const box = (el: Element) => el.getBoundingClientRect();

/** A screen of the captures by its name, or an address of its own. */
async function open(name: ScreenName | `/${string}`) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
  renderApp(name.startsWith('/') ? name : SCREENS[name as ScreenName], client, 'light');
  const main = await screen.findByRole('main', undefined, { timeout: 15_000 });
  await within(main).findByRole('navigation', { name: 'Administration sections' }, { timeout: 15_000 });
  await waitFor(
    () => expect(main.querySelector('[data-with-side], [data-as-section], input[type=file]')).not.toBeNull(),
    {
      timeout: 15_000,
    },
  );
  await settle(() => `${main.innerText}${main.scrollHeight}`);
  // Asked again: the page that loads is another one than the page that is loaded.
  return { main, sections: within(main).getByRole('navigation', { name: 'Administration sections' }) };
}

describe.each(PAGES)('%s', (name, section, beside) => {
  it('ends on the edges of the page at every width, with its section marked', async () => {
    const { main, sections } = await open(name);
    expect(within(sections).getByRole('link', { current: 'page' })).toHaveTextContent(section);

    for (const width of WIDTHS) {
      await page.viewport(width, 900);
      const title = box(main.querySelector('[data-as-controls="title"]')!);
      const content = box(sections.nextElementSibling!);
      expect(title.width).toBeGreaterThan(width - 320);
      expect(content.right).toBeCloseTo(title.right, 0);
      if (!beside) continue;

      const [column, panel] = main.querySelector('[data-with-side]')!.children;
      expect(box(column).left).toBeCloseTo(content.left, 0);
      expect(box(panel).right).toBeCloseTo(title.right, 0);
      expect(box(panel).left - box(column).right).toBeLessThanOrEqual(33);
      // The groups of a form reach the end of their column: none is left with an empty one beside it.
      const groups = [...main.querySelectorAll('[data-field-groups] > *')];
      if (groups.length > 0) {
        expect(Math.max(...groups.map((group) => box(group).right))).toBeCloseTo(box(column).right, 0);
      }
    }
  });
});

it.each(['patterns', 'members', 'shares'])('puts the form of a team beside its %s, up to the edge', async (tab) => {
  await page.viewport(1920, 900);
  const { main } = await open(`/admin?tab=teams&team=${TEAM}&teamTab=${tab}`);
  const title = box(main.querySelector('[data-as-controls="title"]')!);
  const panel = await within(main).findByRole('complementary', { name: /^(Add|Share) a / }, { timeout: 15_000 });
  expect(box(panel).right).toBeCloseTo(title.right, 0);
  expect(within(panel).getByRole('button', { name: /^(Add|Share)/ })).toBeVisible();
  expect(JSON.stringify(await axeViolations(main))).toBe('[]');
});

it('ends on the edge of the page where Integrity says what the chain is for', async () => {
  integrity = 'never';
  await page.viewport(2560, 900);
  const { main } = await open('integrity');
  const title = box(main.querySelector('[data-as-controls="title"]')!);
  const costs = within(main).getByText('It costs');
  // The last of three equal columns.
  expect(box(costs.parentElement!).right).toBeCloseTo(title.right, 0);
});

it.each(['destinations-syslog', 'destinations-webhook', 'holds-new', 'approvals-new', 'approvals-edit'] as const)(
  'shows the buttons of %s without scrolling',
  async (name) => {
    await page.viewport(1440, 900);
    const { main } = await open(name);
    const button = main.querySelector('button[type="submit"]')!;
    expect(box(button).bottom).toBeLessThanOrEqual(900);
    expect(JSON.stringify(await axeViolations(main))).toBe('[]');
  },
);
