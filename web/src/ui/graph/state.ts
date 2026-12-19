import type { components } from '../../kernel/api/schema.d.ts';

type Node = components['schemas']['TopologyNode'];

/** The seven states a tile can be in, each with its own glyph shape and its own words. */
export type StateKind = 'live' | 'standby' | 'behind' | 'split' | 'down' | 'unmanaged' | 'unknown';
export type Tone = Node['tone'];

export const STATE_ORDER: readonly StateKind[] = ['live', 'standby', 'behind', 'split', 'down', 'unmanaged', 'unknown'];

/** What each state is called in the legend. */
export const STATE_WORDS: Record<StateKind, string> = {
  live: 'serving',
  standby: 'standby, in sync',
  behind: 'out of sync or needs attention',
  split: 'split brain',
  down: 'stopped or unreachable',
  unmanaged: 'discovered, no management URL',
  unknown: 'not read yet',
};

/**
 * The short word of a state, for a count ("18 serving, 1 out of sync, 1 down"), the legend and a cell: one vocabulary, so
 * a group's count, its tiles and the legend name a state the same way.
 */
export const STATE_SHORT: Record<StateKind, string> = {
  live: 'serving',
  standby: 'standby',
  behind: 'out of sync',
  split: 'split brain',
  down: 'down',
  unmanaged: 'unmanaged',
  unknown: 'unknown',
};

/** The verdict a tone stands for, in words. */
export const TONE_WORDS: Record<Tone, string> = {
  ok: 'Healthy',
  warn: 'Degraded',
  danger: 'Critical',
  unknown: 'Not fully read',
};

/**
 * The state a node is in: the server's mark when it gives one, else its tone (a Kafka broker has no mark: a warning is
 * behind, a failure is down, an unknown is unknown, and an ok is serving).
 */
export function stateKindOf(node: Pick<Node, 'mark' | 'tone'>): StateKind {
  if (node.mark) return node.mark;
  if (node.tone === 'warn') return 'behind';
  if (node.tone === 'danger') return 'down';
  if (node.tone === 'unknown') return 'unknown';
  return 'live';
}

export type StateCounts = Record<StateKind, number>;

export function countsOf(nodes: ReadonlyArray<Pick<Node, 'mark' | 'tone'>>): StateCounts {
  const counts = Object.fromEntries(STATE_ORDER.map((k) => [k, 0])) as StateCounts;
  for (const node of nodes) counts[stateKindOf(node)] += 1;
  return counts;
}

/** "20 of 20 serving" when all are, else each state that is present: "18 serving, 1 out of sync, 1 down". */
export function countWords(counts: StateCounts, words: Partial<Record<StateKind, string>> = {}): string {
  const total = STATE_ORDER.reduce((sum, k) => sum + counts[k], 0);
  if (total > 0 && counts.live === total) return total + ' of ' + total + ' serving';
  return STATE_ORDER.filter((k) => counts[k] > 0)
    .map((k) => counts[k] + ' ' + (words[k] ?? STATE_SHORT[k]))
    .join(', ');
}

/** A state's short word at the start of a sentence or alone in a cell: "Down", "Out of sync". */
export const stateWord = (kind: StateKind): string =>
  STATE_SHORT[kind].charAt(0).toUpperCase() + STATE_SHORT[kind].slice(1);
