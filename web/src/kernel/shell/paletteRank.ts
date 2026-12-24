import type { SpotlightActionData, SpotlightActionGroupData } from '@mantine/spotlight';

import type { PaletteGroup } from '../feature.ts';

/** The palette's own commands group: last whatever it matches, so a command never crowds a view out. */
export const CONSOLE_GROUP = 'Console';

/** A label word starts with the query: "dead" finds "Dead letters", "letters" finds it as a later word. */
const wordStart = (label: string, query: string) =>
  label.split(/[^\p{L}\p{N}]+/u).some((word) => word.startsWith(query));

/**
 * How well a row matches, lower is better, or null when it does not at all (ADR-0270): 0 its label equals the
 * query, 1 starts with it, 2 a word of it starts with it, 3 contains it, 4 its description or keywords contain it,
 * 5 a feature's source returned it for this query (the server already matched it).
 */
function scoreOf(action: SpotlightActionData, query: string, sourced: ReadonlySet<string>): number | null {
  const label = (action.label ?? '').toLowerCase();
  if (label === query) return 0;
  if (label.startsWith(query)) return 1;
  if (wordStart(label, query)) return 2;
  if (label.includes(query)) return 3;
  const keywords = Array.isArray(action.keywords) ? action.keywords : (action.keywords ?? '').split(',');
  if ([action.description ?? '', ...keywords].join('\n').toLowerCase().includes(query)) return 4;
  return sourced.has(action.id) ? 5 : null;
}

/**
 * The palette's filter: it ranks across groups, which Mantine's default filter cannot (it keeps two tiers and regroups
 * by first appearance). Every row, a hidden feature's included, is scored by the one function above and the rows that
 * match nothing are dropped; rows sort by score within their group, and groups by their best row, each keeping the
 * order it came in on a tie. So a hidden feature lands beside its siblings at the rank its match earns, and that group
 * rises or falls with its best row. A group of fallbacks comes after all that was found, and the Console group stays last. An empty query returns the groups as given.
 */
export function rankPalette(
  query: string,
  groups: PaletteGroup[],
  sourced: ReadonlySet<string>,
): SpotlightActionGroupData[] {
  const needle = query.trim().toLowerCase();
  if (needle === '') return groups;
  return groups
    .map((group, order) => {
      const scored = group.actions
        .map((action, position) => ({ action, position, score: scoreOf(action, needle, sourced) }))
        .filter((row): row is { action: SpotlightActionData; position: number; score: number } => row.score !== null)
        .sort((a, b) => a.score - b.score || a.position - b.position);
      return {
        group: group.group,
        actions: scored.map((row) => row.action),
        best: scored[0]?.score ?? Infinity,
        order,
        // The console's own commands come last, after the offers that match anything.
        tier: group.group === CONSOLE_GROUP ? 2 : Number(group.fallback ?? false),
      };
    })
    .filter((group) => group.actions.length > 0)
    .sort((a, b) => a.tier - b.tier || a.best - b.best || a.order - b.order)
    .map(({ group, actions }) => ({ group, actions }));
}
