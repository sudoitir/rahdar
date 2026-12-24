import { act, renderHook, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { http, HttpResponse } from 'msw';
import type { ReactNode } from 'react';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import { server } from '../../test/setup.ts';
import { useTableState, withWidth } from '../../ui/table/tableState.ts';
import { adopt, claim, keepChange, sendUnsent } from './preferences.ts';
import { usePreferences } from './usePreferences.ts';

const AUDIT = 'as.table.audit';
const wide = (px: number) => JSON.stringify({ v: 1, widths: { user: px }, hidden: [], shown: [], order: [] });

let sent: Record<string, string>[] = [];
/** The server, with what it keeps for `userId`. */
function serve(userId: string, values: Record<string, string>) {
  server.use(
    http.get('*/api/v1/me/preferences', () => HttpResponse.json({ userId, values })),
    http.patch('*/api/v1/me/preferences', async ({ request }) => {
      const body = (await request.json()) as { values: Record<string, string> };
      sent.push(body.values);
      Object.assign(values, body.values);
      return new HttpResponse(null, { status: 204 });
    }),
  );
}

beforeEach(() => {
  localStorage.clear();
  sent = [];
});
afterEach(() => localStorage.clear());

/** A change made in a table: the browser's copy is written, then the change is announced. */
function change(userId: string, key: string, value: string) {
  localStorage.setItem(key, value);
  return keepChange(userId, key);
}

describe('the preferences of an account', () => {
  it("takes over a browser's layout from before the server kept any, once", async () => {
    localStorage.setItem(AUDIT, wide(200));
    localStorage.setItem('as:density', '"comfortable"');
    localStorage.setItem('as:recents', '[]');
    serve('ana', {});
    adopt({ userId: 'ana', values: {} });
    await sendUnsent('ana');
    expect(sent).toEqual([{ [AUDIT]: wide(200), 'as:density': '"comfortable"' }]);
    await sendUnsent('ana');
    expect(sent).toHaveLength(1);
  });

  it('still takes it over when the server did not answer the first time', async () => {
    localStorage.setItem(AUDIT, wide(200));
    claim('ana');
    expect(localStorage.getItem(AUDIT)).toBe(wide(200));
    serve('ana', {});
    adopt({ userId: 'ana', values: {} });
    await sendUnsent('ana');
    expect(sent).toEqual([{ [AUDIT]: wide(200) }]);
  });

  it("shows the account's layout in another browser, over what that one had", () => {
    localStorage.setItem(AUDIT, wide(200));
    adopt({ userId: 'ana', values: { [AUDIT]: wide(300) } });
    expect(localStorage.getItem(AUDIT)).toBe(wide(300));
  });

  it('keeps a change that never reached the server, and sends it at the next load', async () => {
    adopt({ userId: 'ana', values: { [AUDIT]: wide(300) } });
    change('ana', AUDIT, wide(410));
    serve('ana', { [AUDIT]: wide(300) });
    adopt({ userId: 'ana', values: { [AUDIT]: wide(300) } });
    expect(localStorage.getItem(AUDIT)).toBe(wide(410));
    await sendUnsent('ana');
    expect(sent).toEqual([{ [AUDIT]: wide(410) }]);
  });

  it('gives the next account nothing of the one before, and the first its unsent change back', async () => {
    adopt({ userId: 'ana', values: {} });
    change('ana', AUDIT, wide(410));
    serve('ben', { 'as:density': '"compact"' });
    adopt({ userId: 'ben', values: { 'as:density': '"compact"' } });
    expect(localStorage.getItem(AUDIT)).toBeNull();
    expect(localStorage.getItem('as:density')).toBe('"compact"');
    await sendUnsent('ben');
    expect(sent).toEqual([]);

    serve('ana', {});
    adopt({ userId: 'ana', values: {} });
    expect(localStorage.getItem(AUDIT)).toBe(wide(410));
    await sendUnsent('ana');
    expect(sent).toEqual([{ [AUDIT]: wide(410) }]);
  });

  it('drops what a tab of another account left in the copy, and never sends it as this one', async () => {
    adopt({ userId: 'ana', values: {} });
    adopt({ userId: 'ben', values: {} });
    change('ana', AUDIT, wide(500));
    serve('ben', {});
    adopt({ userId: 'ben', values: {} });
    expect(localStorage.getItem(AUDIT)).toBeNull();
    await sendUnsent('ben');
    expect(sent).toEqual([]);
  });

  it('keeps a key changed while another was being sent', async () => {
    adopt({ userId: 'ana', values: {} });
    change('ana', AUDIT, wide(300));
    server.use(
      http.patch('*/api/v1/me/preferences', async ({ request }) => {
        const body = (await request.json()) as { values: Record<string, string> };
        sent.push(body.values);
        if (sent.length === 1) {
          change('ana', 'as.table.users', wide(120));
          change('ana', AUDIT, wide(310));
        }
        return new HttpResponse(null, { status: 204 });
      }),
    );
    await sendUnsent('ana');
    await sendUnsent('ana');
    expect(sent).toEqual([{ [AUDIT]: wide(300) }, { [AUDIT]: wide(310), 'as.table.users': wide(120) }]);
  });

  it('sends the others when the server refuses one', async () => {
    adopt({ userId: 'ana', values: {} });
    change('ana', AUDIT, wide(300));
    change('ana', 'as.table.full', wide(1));
    server.use(
      http.patch('*/api/v1/me/preferences', async ({ request }) => {
        const body = (await request.json()) as { values: Record<string, string> };
        if ('as.table.full' in body.values) return HttpResponse.json({ title: 'Invalid value' }, { status: 400 });
        sent.push(body.values);
        return new HttpResponse(null, { status: 204 });
      }),
    );
    await sendUnsent('ana');
    expect(sent).toEqual([{ [AUDIT]: wide(300) }]);
  });

  it('leaves what the server cannot take in this browser', async () => {
    adopt({ userId: 'ana', values: {} });
    change('ana', AUDIT, 'x'.repeat(8001));
    change('ana', 'as.table.acme/orders', wide(90));
    await sendUnsent('ana');
    expect(sent).toEqual([]);
    adopt({ userId: 'ana', values: {} });
    expect(localStorage.getItem(AUDIT)).toHaveLength(8001);
    expect(localStorage.getItem('as.table.acme/orders')).toBe(wide(90));
  });

  it('ignores a key that is not the account’s, on either side', () => {
    expect(change('ana', 'as:recents', '[]')).toBe(false);
    adopt({ userId: 'ana', values: { 'mantine-color-scheme-value': 'dark' } });
    expect(localStorage.getItem('mantine-color-scheme-value')).toBeNull();
  });
});

describe('usePreferences', () => {
  const client = () => new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const wrap = (qc: QueryClient) =>
    function Wrapper({ children }: { children: ReactNode }) {
      return <QueryClientProvider client={qc}>{children}</QueryClientProvider>;
    };

  it('gives a table the account’s layout, and sends what is changed in it once it settles', async () => {
    serve('ana', { [AUDIT]: wide(300) });
    const wrapper = wrap(client());
    const { result } = renderHook(() => usePreferences('ana'), { wrapper });
    await waitFor(() => expect(result.current.isSuccess).toBe(true));

    const table = renderHook(() => useTableState('audit'), { wrapper });
    expect(table.result.current[0].widths).toEqual({ user: 300 });
    act(() => table.result.current[1]((state) => withWidth(state, 'user', 320)));
    act(() => table.result.current[1]((state) => withWidth(state, 'user', 340)));
    await waitFor(() => expect(sent).toEqual([{ [AUDIT]: wide(340) }]), { timeout: 4000 });
  });

  it('leaves the browser’s copy in use when the server does not answer', async () => {
    localStorage.setItem(AUDIT, wide(200));
    server.use(http.get('*/api/v1/me/preferences', () => HttpResponse.json({ title: 'x' }, { status: 503 })));
    const { result } = renderHook(() => usePreferences('ana'), { wrapper: wrap(client()) });
    await waitFor(() => expect(result.current.isSuccess).toBe(true));
    expect(localStorage.getItem(AUDIT)).toBe(wide(200));
  });

  it('waits for a slow server only briefly', async () => {
    localStorage.setItem(AUDIT, wide(200));
    server.use(http.get('*/api/v1/me/preferences', () => new Promise<never>(() => {})));
    const { result } = renderHook(() => usePreferences('ana'), { wrapper: wrap(client()) });
    await waitFor(() => expect(result.current.isLoading).toBe(false), { timeout: 4000 });
    expect(localStorage.getItem(AUDIT)).toBe(wide(200));
  });
});
