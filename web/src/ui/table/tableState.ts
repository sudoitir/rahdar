import { useCallback, useContext, useEffect, useState } from 'react';

import { announceStored } from '../stored.ts';
import { showLayout, TableLayouts } from './tableLayouts.ts';

/**
 * What a viewer has done to one table (ADR-0161): the widths they set, the columns they hid or chose
 * to show, and their order. Stored in the browser and with the account, never in the URL.
 */
export interface TableState {
  v: 1;
  /** Widths in px a viewer set. Each is a hard track: fitting never shrinks it. */
  widths: Record<string, number>;
  /** Columns the viewer hid. */
  hidden: string[];
  /** Columns the viewer chose to show, which the solver never hides for lack of room. */
  shown: string[];
  /** Column ids in the order the viewer wants; ids it does not list follow in their own order. */
  order: string[];
  /** Columns that stay in view beside the first one. Absent when there are none, as in a state stored before there were any. */
  pinned?: string[];
  /** The column whose equal values stand together. */
  group?: string;
}

export const EMPTY_TABLE_STATE: TableState = { v: 1, widths: {}, hidden: [], shown: [], order: [] };

/** The narrowest a viewer can make a column. */
export const MIN_COLUMN_WIDTH = 48;
const MAX_COLUMN_WIDTH = 4000;

/** What every table's storage key starts with. */
export const TABLE_PREFIX = 'as.table.';
const storageName = (storageKey: string) => TABLE_PREFIX + storageKey;

function idList(value: unknown): string[] {
  return Array.isArray(value) ? value.filter((id): id is string => typeof id === 'string') : [];
}

/** The state a stored string holds, or the empty one when it is missing, not JSON, or from another shape. */
export function parseTableState(raw: string | null): TableState {
  try {
    const value: unknown = JSON.parse(raw ?? 'null');
    if (!value || typeof value !== 'object' || (value as { v?: unknown }).v !== 1) return EMPTY_TABLE_STATE;
    const { widths, hidden, shown, order, pinned, group } = value as Record<string, unknown>;
    const sane: Record<string, number> = {};
    if (widths && typeof widths === 'object') {
      for (const [id, width] of Object.entries(widths)) {
        if (
          typeof width === 'number' &&
          Number.isFinite(width) &&
          width >= MIN_COLUMN_WIDTH &&
          width <= MAX_COLUMN_WIDTH
        ) {
          sane[id] = Math.round(width);
        }
      }
    }
    const pins = idList(pinned);
    return {
      v: 1,
      widths: sane,
      hidden: idList(hidden),
      shown: idList(shown),
      order: idList(order),
      ...(pins.length > 0 ? { pinned: pins } : {}),
      ...(typeof group === 'string' && group ? { group } : {}),
    };
  } catch {
    return EMPTY_TABLE_STATE;
  }
}

/** The stored state for a table, or the empty one when it has no key or storage is unavailable. */
export function readTableState(storageKey: string | undefined): TableState {
  if (!storageKey) return EMPTY_TABLE_STATE;
  try {
    return parseTableState(localStorage.getItem(storageName(storageKey)));
  } catch {
    return EMPTY_TABLE_STATE;
  }
}

function writeTableState(storageKey: string | undefined, state: TableState) {
  if (!storageKey) return;
  try {
    localStorage.setItem(storageName(storageKey), JSON.stringify(state));
    announceStored(storageName(storageKey));
  } catch {
    // Storage full or blocked: the state still holds for this visit.
  }
}

/** The state with `id` set to `width` px, within what a column can be. */
export function withWidth(state: TableState, id: string, width: number): TableState {
  const clamped = Math.round(Math.min(Math.max(width, MIN_COLUMN_WIDTH), MAX_COLUMN_WIDTH));
  return { ...state, widths: { ...state.widths, [id]: clamped } };
}

/** The state with `id` back to fitting. */
export function withoutWidth(state: TableState, id: string): TableState {
  return { ...state, widths: Object.fromEntries(Object.entries(state.widths).filter(([other]) => other !== id)) };
}

/** The state with every width back to fitting. */
export function withoutWidths(state: TableState): TableState {
  return { ...state, widths: {} };
}

/** The state with `id` shown (and kept shown) or hidden. */
export function withVisibility(state: TableState, id: string, visible: boolean): TableState {
  const others = (ids: string[]) => ids.filter((other) => other !== id);
  return visible
    ? { ...state, hidden: others(state.hidden), shown: [...others(state.shown), id] }
    : { ...withPins(state, id, false), shown: others(state.shown), hidden: [...others(state.hidden), id] };
}

/** The state without a `pinned` list when nothing is pinned, so it equals one stored before columns could be. */
function withPins({ pinned = [], ...state }: TableState, id: string, on: boolean): TableState {
  const others = pinned.filter((other) => other !== id);
  const next = on ? [...others, id] : others;
  return next.length > 0 ? { ...state, pinned: next } : state;
}

/** The state with `id` kept in view beside the first column, or not. A pinned column is shown. */
export function withPinned(state: TableState, id: string, on: boolean): TableState {
  const next = withPins(state, id, on);
  return on ? { ...next, hidden: next.hidden.filter((other) => other !== id) } : next;
}

/** The state with rows grouped by `id`, or by nothing. */
export function withGroup(state: TableState, id: string | undefined): TableState {
  const next = { ...state };
  if (id) next.group = id;
  else delete next.group;
  return next;
}

/** The columns with the pinned ones right after the first, each part in the order it had. */
export function pinColumns<C extends { id: string }>(columns: C[], pinned: string[] = []): C[] {
  const [first, ...rest] = columns;
  if (pinned.length === 0 || !first) return columns;
  const isPinned = (column: C) => pinned.includes(column.id);
  return [first, ...rest.filter(isPinned), ...rest.filter((column) => !isPinned(column))];
}

/**
 * The columns in the order a viewer chose: those it lists first, in its order, then the rest as
 * declared. An id the table no longer has is ignored. The first declared column identifies a row and
 * stays first, whatever the stored order says.
 */
export function orderColumns<C extends { id: string }>(columns: C[], order: string[]): C[] {
  const [first, ...rest] = columns;
  if (order.length === 0 || !first) return columns;
  const byId = new Map(rest.map((column) => [column.id, column]));
  const listed = order.flatMap((id) => byId.get(id) ?? []);
  return [first, ...listed, ...rest.filter((column) => !order.includes(column.id))];
}

/**
 * The state with `id` moved one place earlier (`-1`) or later (`1`) among `ids`, which are every
 * column's id in the order now shown. The first column stays first, so nothing moves before it, and a
 * move past either end leaves the state as it was.
 */
export function withMovedColumn(state: TableState, ids: string[], id: string, by: -1 | 1): TableState {
  const from = ids.indexOf(id);
  const to = from + by;
  if (from < 1 || to < 1 || to >= ids.length) return state;
  const order = [...ids];
  [order[from], order[to]] = [order[to], order[from]];
  return { ...state, order };
}

/**
 * A table's state, read from `as.table.<storageKey>` and read again whenever the key changes (a view
 * that serves several resource kinds keeps each kind's widths apart). Without a key the state lasts
 * as long as the table is shown. `update` writes through to storage, except while a saved view is open
 * (`TableLayouts`): then the state starts from the view's and a change stays on the page.
 */
export function useTableState(
  storageKey: string | undefined,
): [TableState, (change: (state: TableState) => TableState) => void] {
  const open = useContext(TableLayouts);
  const from = open?.id;
  const read = () => ({
    key: storageKey,
    from,
    state:
      open && storageKey && storageKey in open.layouts
        ? parseTableState(JSON.stringify(open.layouts[storageKey]))
        : readTableState(storageKey),
  });
  const [held, setHeld] = useState(read);
  let current = held;
  if (held.key !== storageKey || held.from !== from) {
    current = read();
    setHeld(current);
  }
  const { state } = current;
  useEffect(() => (storageKey ? showLayout(storageKey, state) : undefined), [storageKey, state]);
  const update = useCallback((change: (state: TableState) => TableState) => {
    setHeld((prev) => {
      const next = change(prev.state);
      if (prev.from === undefined) writeTableState(prev.key, next);
      return { ...prev, state: next };
    });
  }, []);
  return [state, update];
}
