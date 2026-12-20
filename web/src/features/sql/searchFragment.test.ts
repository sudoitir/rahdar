import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { renderHook } from '@testing-library/react';

import {
  FRAGMENT_DELAY_MS,
  formatSearchFragment,
  parseSearchFragment,
  useSearchFragment,
  writeSearchFragment,
} from './searchFragment.ts';

const QUERY = "SELECT * FROM orders WHERE status = 'a&b' AND note LIKE '%100%'";

describe('the Message search fragment', () => {
  beforeEach(() => {
    globalThis.history.replaceState({ key: 'router' }, '', '/search');
  });
  afterEach(() => {
    vi.useRealTimers();
  });

  it('round-trips a query with reserved characters and the live flag', () => {
    const fragment = formatSearchFragment({ q: QUERY, live: true });
    expect(fragment).not.toContain(' ');
    expect(fragment).toContain('&live=1');
    expect(parseSearchFragment(`#${fragment}`)).toEqual({ q: QUERY, live: true });
  });

  it('is empty for an idle page', () => {
    expect(formatSearchFragment({ q: '', live: false })).toBe('');
    expect(parseSearchFragment('')).toEqual({ q: '', live: false });
  });

  it('reads a broken escape as no query, and ignores what it does not know', () => {
    expect(parseSearchFragment('#q=%E0%A4%A&live=1')).toEqual({ q: '', live: true });
    expect(parseSearchFragment('#x=1&live=0&stray')).toEqual({ q: '', live: false });
  });

  it('writes with replaceState, keeping the router state and adding no history entry', () => {
    const before = globalThis.history.length;
    writeSearchFragment({ q: 'SELECT 1' });
    expect(globalThis.location.hash).toBe('#q=SELECT%201');
    expect(globalThis.history.state).toEqual({ key: 'router' });
    expect(globalThis.history.length).toBe(before);
    writeSearchFragment({ q: '' });
    expect(globalThis.location.hash).toBe('');
  });

  it('reads the fragment once and writes 500 ms after the last edit, or at once on a run', () => {
    vi.useFakeTimers();
    globalThis.history.replaceState(null, '', '/search#q=SELECT%20*&live=1');
    const { result, rerender } = renderHook(() => useSearchFragment());
    expect(result.current.initial).toEqual({ q: 'SELECT *', live: true });

    result.current.schedule({ q: 'a' });
    vi.advanceTimersByTime(FRAGMENT_DELAY_MS - 1);
    result.current.schedule({ q: 'ab' });
    vi.advanceTimersByTime(FRAGMENT_DELAY_MS - 1);
    expect(globalThis.location.hash).toBe('#q=SELECT%20*&live=1');
    vi.advanceTimersByTime(1);
    expect(globalThis.location.hash).toBe('#q=ab');

    globalThis.history.replaceState(null, '', '/search#q=zzz');
    rerender();
    expect(result.current.initial).toEqual({ q: 'SELECT *', live: true });
    result.current.flush({ q: 'run', live: false });
    expect(globalThis.location.hash).toBe('#q=run');
  });
});
