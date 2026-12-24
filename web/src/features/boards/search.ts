import { readWindow, type TimeWindow } from '../../kernel/time/window.ts';

/** A board's navigable state. */
export interface BoardSearch extends TimeWindow {
  /** One cluster every panel is narrowed to. */
  cluster?: string;
  /** The board is being changed. */
  edit?: true;
}

export function validateBoardSearch(raw: Record<string, unknown>): BoardSearch {
  const out: BoardSearch = {};
  if (typeof raw.cluster === 'string' && raw.cluster) out.cluster = raw.cluster;
  if (raw.edit === true) out.edit = true;
  const window = readWindow(raw);
  // A chart has two ends: a window open at one of them is not one it can draw.
  return window?.range || (window?.from && window.to) ? { ...out, ...window } : out;
}
