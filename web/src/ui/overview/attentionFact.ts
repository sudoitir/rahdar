import type { AttentionRow } from './AttentionList.tsx';

/** One severity of the open items, as the health card shows it beside the verdict: "4 critical", "at least 3 warning". */
export interface AttentionCount {
  severity: 'critical' | 'warning';
  count: number;
  /** The list was cut inside this severity, so the count is a floor. */
  atLeast: boolean;
}

const count = (rows: readonly AttentionRow[], severity: AttentionRow['severity']) =>
  rows.filter((row) => row.severity === severity).length;

/**
 * What a list of attention items adds up to, for the health card, so a verdict the server reached on reachability
 * alone never reads as all-clear beside a list of critical items. Critical first, then warnings; information is left
 * to the list. The rows are most severe first, so when `more` are not listed and the last listed is of a severity,
 * that count is a floor ("at least"), and a less severe one cannot be counted at all. Empty when nothing critical or
 * warning is listed.
 */
export function attentionCounts(rows: readonly AttentionRow[], more = 0): AttentionCount[] {
  const critical = count(rows, 'critical');
  const warning = count(rows, 'warning');
  const last = rows.at(-1)?.severity;
  const cut = more > 0;
  const counts: AttentionCount[] = [];
  if (critical > 0) counts.push({ severity: 'critical', count: critical, atLeast: cut && last === 'critical' });
  // When the list is cut inside the critical items, the warnings past it are not known at all.
  const warningsKnown = !(cut && last === 'critical');
  if (warning > 0 && warningsKnown)
    counts.push({ severity: 'warning', count: warning, atLeast: cut && last === 'warning' });
  return counts;
}

/** A count in words: "4 critical", "at least 3 warning". */
export const countWords = ({ severity, count: n, atLeast }: AttentionCount): string =>
  `${atLeast ? 'at least ' : ''}${n} ${severity}`;

/**
 * The notes of a health card that are not already a row of the attention list beside it: a note that opens with a
 * listed item's subject repeats that row, which carries the same item with its link. A note about anything else (a
 * node that did not answer, a cause the list has no row for) stays.
 */
export function notesNotListed(notes: readonly string[], rows: readonly AttentionRow[]): string[] {
  const subjects = rows.map((row) => row.subject.trim()).filter((subject) => subject.length > 0);
  return notes.filter(
    (note) => !subjects.some((subject) => note.startsWith(subject) && /^[\s:,]/.test(note.slice(subject.length))),
  );
}
