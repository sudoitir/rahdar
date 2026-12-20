import type { SearchMark } from './api.ts';
import { columnOf } from './queryEdits.ts';

/** An example of the grammar, shown while the editor is empty; the visible label above the editor names the field. */
export const EDITOR_PLACEHOLDER = "e.g. SELECT * FROM orders WHERE status = 'FAILED'";

/** What the live region says of a plan's marks, once per answer: "1 error: Unknown column staus at column 34". */
export function describeMarks(text: string, marks: readonly SearchMark[]): string {
  const errors = marks.filter((m) => m.severity === 'error');
  const warnings = marks.filter((m) => m.severity === 'warning');
  if (errors.length === 0 && warnings.length === 0) return '';
  const first = errors[0] ?? warnings[0];
  const counts = [
    errors.length > 0 ? `${errors.length} error${errors.length === 1 ? '' : 's'}` : null,
    warnings.length > 0 ? `${warnings.length} warning${warnings.length === 1 ? '' : 's'}` : null,
  ]
    .filter(Boolean)
    .join(', ');
  if (!first) return counts;
  return `${counts}: ${first.message}${first.range ? ` at column ${columnOf(text, first.range.from)}` : ''}`;
}
