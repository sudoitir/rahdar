import { useEffect, useRef } from 'react';

/**
 * What the address fragment of Message search holds (ADR-0273): the query text and whether to tail. The fragment is
 * never sent to the server, so a link carries a query without putting its text in a request, a proxy log or a
 * Referer. It is read once when the page opens and written with `history.replaceState`, never a navigation, so
 * the router's scroll reset and its history entries are left alone.
 */
export interface SearchFragment {
  /** The query text; empty when the link carried none. */
  q: string;
  /** Whether the link opens tailing. */
  live: boolean;
}

/** How long after the last edit the fragment is written. */
export const FRAGMENT_DELAY_MS = 500;

/** Reads a fragment (with or without its `#`). Anything malformed reads as absent, never as an error. */
export function parseSearchFragment(hash: string): SearchFragment {
  const out: SearchFragment = { q: '', live: false };
  const body = hash.startsWith('#') ? hash.slice(1) : hash;
  for (const part of body.split('&')) {
    const eq = part.indexOf('=');
    if (eq < 0) continue;
    const name = part.slice(0, eq);
    const value = part.slice(eq + 1);
    if (name === 'q') {
      try {
        out.q = decodeURIComponent(value);
      } catch {
        // A truncated escape is a broken link: open an empty page rather than a half query.
        out.q = '';
      }
    } else if (name === 'live') {
      out.live = value === '1';
    }
  }
  return out;
}

/** The fragment for a state, without its `#`; empty for an idle page, so it has a clean address. */
export function formatSearchFragment(state: Partial<SearchFragment>): string {
  const parts: string[] = [];
  if (state.q) parts.push(`q=${encodeURIComponent(state.q)}`);
  if (state.live) parts.push('live=1');
  return parts.join('&');
}

/** The current address with the fragment replaced; the router's own history state is kept. */
export function writeSearchFragment(state: Partial<SearchFragment>): void {
  const fragment = formatSearchFragment(state);
  const { pathname, search } = globalThis.location;
  globalThis.history.replaceState(
    globalThis.history.state,
    '',
    `${pathname}${search}${fragment ? `#${fragment}` : ''}`,
  );
}

/** The fragment as the page found it, read once. */
export function readSearchFragment(): SearchFragment {
  return parseSearchFragment(globalThis.location.hash);
}

/**
 * The page's side of the fragment: `initial` is read once on mount; `schedule` writes 500 ms after its last call
 * (an edit); `flush` writes at once (a run). Pending work is dropped when the page unmounts.
 */
export function useSearchFragment(): {
  initial: SearchFragment;
  schedule: (state: Partial<SearchFragment>) => void;
  flush: (state: Partial<SearchFragment>) => void;
} {
  const initial = useRef<SearchFragment | null>(null);
  initial.current ??= readSearchFragment();
  const timer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  const controls = useRef({
    schedule: (state: Partial<SearchFragment>) => {
      clearTimeout(timer.current);
      timer.current = setTimeout(() => writeSearchFragment(state), FRAGMENT_DELAY_MS);
    },
    flush: (state: Partial<SearchFragment>) => {
      clearTimeout(timer.current);
      writeSearchFragment(state);
    },
  });
  useEffect(() => () => clearTimeout(timer.current), []);
  return { initial: initial.current, ...controls.current };
}
