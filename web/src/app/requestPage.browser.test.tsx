import { QueryClient } from '@tanstack/react-query';
import { screen, waitFor, within } from '@testing-library/react';
import { page, userEvent } from 'vitest/browser';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { renderApp } from '../test/appShell.tsx';
import { axeViolations, SCHEMES, settle, type Scheme } from '../test/browser.tsx';
import { answer } from '../test/captures/answers.ts';
import { approvalsAnswer } from '../test/captures/approvals.ts';
import { NOW_ISO, SCREENS } from '../test/captures/screens.ts';
import { holdByKeyboard } from '../test/hold.ts';

/** The page on which somebody decides a change: all of it in the window it is made for, whatever the change. */

const WINDOWS = [
  [1440, 900],
  [1280, 800],
] as const;

let state = '';
let decided: unknown[] = [];

beforeEach(() => {
  decided = [];
  vi.useFakeTimers({ toFake: ['Date'], now: Date.parse(NOW_ISO) });
  vi.stubGlobal('fetch', (input: RequestInfo | URL, init?: RequestInit) => {
    const url = new URL(input instanceof Request ? input.url : String(input), location.origin);
    const method = (init?.method ?? 'GET').toUpperCase();
    if (method === 'POST' && url.pathname.endsWith('/decision')) {
      decided.push(JSON.parse(init?.body as string));
      state = 'approved';
      return Promise.resolve(Response.json(approvalsAnswer(state, 'GET', new URL(url.href.replace('/decision', '')))));
    }
    const body = approvalsAnswer(state, method, url) ?? (method === 'GET' ? answer(url) : undefined);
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
  document.documentElement.style.removeProperty('--as-hold-duration');
  await page.viewport(1920, 1080);
});

async function open(name: string, scheme: Scheme = 'light') {
  state = name;
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  renderApp(SCREENS['approvals-request'], client, scheme);
  const main = await screen.findByRole('main', undefined, { timeout: 15_000 });
  await within(main).findByRole('list', { name: 'Progress' }, { timeout: 15_000 });
  await settle(() => `${main.innerText}${main.scrollHeight}`);
  return main;
}

const bottom = (el: Element) => el.getBoundingClientRect().bottom;

it.each(['purge', 'setting', 'role', 'bulk', 'policy'])('is read and decided without scrolling: %s', async (kind) => {
  await page.viewport(...WINDOWS[0]);
  const main = await open(kind);
  for (const [width, height] of WINDOWS) {
    await page.viewport(width, height);
    expect(document.documentElement.scrollHeight).toBeLessThanOrEqual(height);
    expect(bottom(within(main).getByRole('button', { name: 'Approve…' }))).toBeLessThanOrEqual(height);
    expect(bottom(within(main).getByText('Technical details'))).toBeLessThanOrEqual(height);
  }
});

describe.each(SCHEMES)('in the %s scheme', (scheme) => {
  it.each(['purge', 'policy', 'near', 'mine', 'rejected', 'partial'])('is accessible: %s', async (kind) => {
    await page.viewport(1440, 900);
    const main = await open(kind, scheme);
    within(main).getByText('Technical details').click();
    expect(JSON.stringify(await axeViolations(main))).toBe('[]');
  });
});

it('is approved with the keyboard alone, by holding the button', async () => {
  await page.viewport(1440, 900);
  document.documentElement.style.setProperty('--as-hold-duration', '40ms');
  const main = await open('purge');
  within(main).getByRole('button', { name: 'Approve…' }).focus();
  await userEvent.keyboard('{Enter}');
  const dialog = await screen.findByRole('dialog', { name: 'Approve this request?' });
  expect(dialog).toHaveTextContent('18,240 messages in orders.dlq on eu-west-artemis will be deleted for good.');
  const approve = within(dialog).getByRole('button', { name: 'Approve' });
  approve.focus();
  await holdByKeyboard(approve);
  await waitFor(() => expect(decided).toHaveLength(1));
  expect(decided[0]).toMatchObject({ vote: 'APPROVE', paramsHash: 'hash-1' });
  expect(await within(main).findByText('As it was asked')).toBeVisible();
});
