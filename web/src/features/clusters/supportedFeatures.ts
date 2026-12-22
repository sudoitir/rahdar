import type { FeatureEntry } from '../../kernel/shell/useClusterFeature.ts';

/** How the feature stands on a cluster, in the words the list shows. */
export interface StateWord {
  text: string;
  /** Warning where something an operator can fix is wrong; never colour alone. */
  tone?: 'warning';
}

/** A read that some nodes report and others do not: it works, with a note. */
export function partlyReported(entry: FeatureEntry): { reporting: number; total: number } | null {
  if (entry.access !== 'READ' || entry.state !== 'AVAILABLE') return null;
  const total = entry.nodes.length;
  const reporting = entry.nodes.filter((n) => n.supported).length;
  const behind = entry.nodes.some((n) => !n.supported && !n.unknown);
  return behind && reporting > 0 ? { reporting, total } : null;
}

export function stateWord(entry: FeatureEntry): StateWord {
  const partly = partlyReported(entry);
  if (partly) return { text: `Partly · ${partly.reporting} of ${partly.total} nodes`, tone: 'warning' };
  switch (entry.state) {
    case 'AVAILABLE':
      return { text: entry.reason ? 'Limited' : 'Available' };
    case 'UNAVAILABLE':
      return { text: 'Not available', tone: 'warning' };
    case 'REFUSED':
      return { text: 'Refused by the broker', tone: 'warning' };
    case 'UNKNOWN':
      return { text: entry.access === 'WRITE' ? 'Not yet tried' : 'Unknown' };
    case 'NOT_APPLICABLE':
      return { text: 'Not on this system' };
  }
}

/** What stands over the remedy: a right to grant is not a feature to turn on. */
export function remedyTitle(entry: FeatureEntry): string {
  if (entry.state === 'REFUSED') return 'What to grant';
  return entry.remedy?.cause === 'mode' ? 'What it depends on' : 'How to turn it on';
}

/** Whether the row has anything more to say than its state word. */
export function expandable(entry: FeatureEntry): boolean {
  return entry.state !== 'AVAILABLE' || entry.reason !== '' || partlyReported(entry) !== null;
}

/** Whether the "Not available" filter keeps the row: what an operator can still turn on, or that works only in part. */
export function isGap(entry: FeatureEntry): boolean {
  return entry.state === 'UNAVAILABLE' || entry.state === 'REFUSED' || partlyReported(entry) !== null;
}
