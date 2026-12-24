import { readWindow, withoutWindow } from '../time/window.ts';

type Search = Readonly<Record<string, unknown>>;

const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;
const LINK = 'open.';

/** The page is shown without a view on purpose, so the one it opens with stays closed until the page is opened anew. */
export const NO_VIEW = 'none';

/**
 * `saved` in the address of any page. An id is the open view, beside the filter as it is now; `open.<id>`, as "Copy
 * link" gives, asks for the view to be filled in; `none` is {@link NO_VIEW}.
 */
export function savedSearch(raw: Record<string, unknown>): { saved?: string } {
  const { saved } = raw;
  if (typeof saved !== 'string') return {};
  const id = saved.startsWith(LINK) ? saved.slice(LINK.length) : saved;
  return saved === NO_VIEW || UUID.test(id) ? { saved } : {};
}

export const viewLink = (id: string) => `saved=${LINK}${id}`;

/** The view an address names, and whether it still has to be filled in. */
export function readSaved(search: Search): { id?: string; fill: boolean } {
  const saved = savedSearch(search).saved;
  if (!saved || saved === NO_VIEW) return { fill: false };
  return saved.startsWith(LINK) ? { id: saved.slice(LINK.length), fill: true } : { id: saved, fill: false };
}

/** The search that shows a view: its own values, and the time looked at now when it holds none. */
export function searchOf(view: { id: string; search: Search }, now: Search): Record<string, unknown> {
  return { ...(readWindow(view.search) ? {} : readWindow(now)), ...view.search, saved: view.id };
}

/** Whether an address says nothing about the page but perhaps a time. */
export const isBare = (search: Search) => Object.keys(withoutWindow(search)).length === 0;
