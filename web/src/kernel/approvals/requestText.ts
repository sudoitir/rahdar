import { formatNumber } from '../../ui/number.ts';
import { timesInWords } from '../time/time.ts';
import type { HeldDisplayRow, HeldOperationDetail } from './api.ts';
import { effectLabel } from './words.ts';

/** The first sentence of `text` and what comes after it. */
export function firstSentence(text: string): [first: string, rest: string] {
  const end = /[.!?]\s+(?=\S)/.exec(text);
  return end ? [text.slice(0, end.index + 1), text.slice(end.index + end[0].length)] : [text, ''];
}

const PART_OF_A_NAME = /[\p{L}\p{N}_\-/:]/u;

/** Whether `text` says `value` as a word of its own: "orders" is not said by "orders.dlq". */
export function says(text: string, value: string): boolean {
  const [all, one] = [text.toLowerCase(), value.toLowerCase()];
  if (!one) return false;
  for (let at = all.indexOf(one); at >= 0; at = all.indexOf(one, at + 1)) {
    const before = all[at - 1] ?? ' ';
    const after = all[at + one.length] ?? ' ';
    const goesOn = after === '.' && PART_OF_A_NAME.test(all[at + one.length + 1] ?? ' ');
    if (before !== '.' && !PART_OF_A_NAME.test(before) && !PART_OF_A_NAME.test(after) && !goesOn) return true;
  }
  return false;
}

/** A short value, such as "yes" or "3", is said only where what it is about is said too. */
const saysRow = (text: string, row: HeldDisplayRow) =>
  row.to != null && says(text, row.to) && (row.to.length >= 4 || says(text, row.label));

export type RequestText = Readonly<{
  /** What it does, when that is more than the title says. */
  lead: string | null;
  more: string;
  /** What is new or different and neither the title nor the lead has said. */
  rows: HeldDisplayRow[];
  /** How much it touches, when nothing above says it and it is more than one thing. */
  reach: string | null;
  /** Whether the rows list everything it touches, so that counting it tells nothing. */
  listed: boolean;
}>;

/** What a page says about a request under its title, each fact once. */
export function requestText({ operation, effect, display, clusterName }: HeldOperationDetail): RequestText {
  const [lead, more] = firstSentence(timesInWords(effect?.detail ?? ''));
  const said = `${operation.summary}\n${lead}\n${more}`;
  const rows = display.filter((row) => {
    if (row.from != null) return row.from !== row.to || row.from === '[redacted]';
    if (row.label === 'Cluster' && clusterName != null && row.to === clusterName) return false;
    return !saysRow(said, row);
  });
  const listed = effect != null && rows.filter((row) => row.from != null).length >= effect.count;
  const reach =
    !listed &&
    effect &&
    effect.count > 1 &&
    !says(said, formatNumber(effect.count)) &&
    !says(said, String(effect.count))
      ? effectLabel(effect)
      : null;
  return { lead: lead || null, more, rows, reach, listed };
}

/** The page of the run a bulk request starts, with every queue and what became of it; null for any other request. */
export function bulkRunPath({ operation, params }: HeldOperationDetail): string | null {
  if (operation.type !== 'bulk.execute' || !operation.clusterId) return null;
  try {
    const { runId } = JSON.parse(params) as { runId?: unknown };
    return typeof runId === 'string' ? `/clusters/${operation.clusterId}/bulk/${runId}` : null;
  } catch {
    return null;
  }
}
