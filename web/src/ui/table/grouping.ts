import type { Column } from './columns.ts';
import { cellText } from './measurement.ts';

/**
 * The rows with equal values of `column` together, and what stands above the first of each group. Groups come in the
 * order their first row had and rows keep theirs, so the sort still shows. With `paged` the list goes on beyond
 * these rows, and a count says that it is of this page.
 */
export function groupRows<T>(
  data: T[],
  column: Column<T>,
  paged: boolean,
): { rows: T[]; dividers: ReadonlyMap<number, string> } {
  const groups = new Map<string, T[]>();
  for (const row of data) {
    const value = cellText(column.accessor(row), column.kind);
    const group = groups.get(value);
    if (group) group.push(row);
    else groups.set(value, [row]);
  }
  const rows: T[] = [];
  const dividers = new Map<number, string>();
  for (const [value, members] of groups) {
    const name = value && value !== '—' ? value : `No ${column.header.toLowerCase()}`;
    dividers.set(rows.length, `${name} · ${cellText(members.length, 'number')}${paged ? ' on this page' : ''}`);
    rows.push(...members);
  }
  return { rows, dividers };
}
