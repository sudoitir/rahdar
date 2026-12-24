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

/** From the first quotation mark to the last: names that people chose, which may read like anything else on the page. */
function quoted(text: string): string {
  const from = text.search(/["“]/);
  const to = Math.max(text.lastIndexOf('"'), text.lastIndexOf('”'));
  return from >= 0 && to > from ? text.slice(from, to + 1) : '';
}

const unquoted = (text: string) => {
  const names = quoted(text);
  return names ? text.replace(names, () => ' ') : text;
};

/** Whether a sentence says that something is at the place `name`, and not that something else is called so. */
export const saysPlace = (text: string, name: string) =>
  ['on', 'in', 'cluster', 'environment'].some((word) => says(unquoted(text), `${word} ${name}`));

const saysLabelled = (text: string, label: string, value: string) =>
  says(text, `${label} ${value}`) || says(text, `${label}: ${value}`);

/** What an operation acts on, by the label of its row. The server's titles name it, often without the label. */
const TARGETS = ['Queue', 'Topic', 'Address'];

const KINDS = [...TARGETS, 'Subscription', 'Group', 'Connector'];

/** Whether a title names the target `to`, and not something of another kind that is called the same. */
const saysTarget = (title: string, label: string, to: string) =>
  TARGETS.includes(label) && says(title, to) && !KINDS.some((kind) => kind !== label && saysLabelled(title, kind, to));

/**
 * Whether the title or the sentences under it say a row already. The requester chooses the names in the title, and a
 * policy may well be called "30 days": a value counts as said there only with its label. The sentences are the
 * server's own, so a value in them is enough, unless the title has it too and it may be such a name.
 */
function saysRow(summary: string, sentences: string, { label, to }: HeldDisplayRow): boolean {
  if (to == null) return false;
  const title = unquoted(summary);
  const names = quoted(summary)
    .split(/["“”]/)
    .filter((name) => name.trim() !== '');
  if (saysLabelled(title, label, to) || saysTarget(title, label, to)) return true;
  if (names.includes(to) && (label === 'Name' || says(title, label))) return true;
  const own = names.reduce((text, name) => text.replaceAll(name, ' '), sentences);
  if (saysLabelled(own, label, to)) return true;
  return !says(title, to) && says(own, to) && (to.length >= 4 || says(own, label));
}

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
  const sentences = `${lead}\n${more}`;
  const rows = display.filter((row) => {
    // A change is never left out, also when both sides read the same: a secret does, before and after.
    if (row.from != null) return true;
    if (row.label === 'Cluster' && clusterName != null && row.to === clusterName) return false;
    return !saysRow(operation.summary, sentences, row);
  });
  const listed = effect != null && rows.filter((row) => row.from != null).length >= effect.count;
  const reach =
    !listed &&
    effect &&
    effect.count > 1 &&
    !says(sentences, formatNumber(effect.count)) &&
    !says(sentences, String(effect.count)) &&
    !says(unquoted(operation.summary), effectLabel(effect))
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
