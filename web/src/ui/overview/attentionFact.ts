import type { AttentionRow } from './AttentionList.tsx';

const count = (rows: readonly AttentionRow[], severity: AttentionRow['severity']) =>
  rows.filter((row) => row.severity === severity).length;

/**
 * What a list of attention items adds up to, for the health card, so a verdict the server reached on reachability
 * alone never reads as all-clear above a list of critical items: "3 critical and 5 warning items need attention".
 * Critical first, then warnings; information is left to the list. The rows are most severe first, so when `more` are
 * not listed and the last listed is of a severity, that count is a floor and says "at least", and a less severe one
 * cannot be counted at all. Null when nothing critical or warning is listed.
 */
export function attentionFact(rows: readonly AttentionRow[], more = 0): string | null {
  const critical = count(rows, 'critical');
  const warning = count(rows, 'warning');
  if (critical + warning === 0) return null;
  const last = rows.at(-1)?.severity;
  const cut = more > 0;
  const parts: string[] = [];
  if (critical > 0) parts.push(`${cut && last === 'critical' ? 'at least ' : ''}${critical} critical`);
  // When the list is cut inside the critical items, the warnings past it are not known at all.
  const warningsKnown = !(cut && last === 'critical');
  if (warning > 0 && warningsKnown) parts.push(`${cut && last === 'warning' ? 'at least ' : ''}${warning} warning`);
  const total = critical + (warningsKnown ? warning : 0);
  const many = total > 1 || cut;
  return `${parts.join(' and ')} ${many ? 'items need' : 'item needs'} attention`;
}
