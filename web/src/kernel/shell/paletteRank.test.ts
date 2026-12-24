import type { SpotlightActionData, SpotlightActionGroupData } from '@mantine/spotlight';
import { describe, expect, it } from 'vitest';

import { rankPalette } from './paletteRank.ts';

const row = (id: string, label: string, extra: Partial<SpotlightActionData> = {}): SpotlightActionData => ({
  id,
  label,
  ...extra,
});
const group = (name: string, ...actions: SpotlightActionData[]): SpotlightActionGroupData => ({ group: name, actions });
const ids = (groups: SpotlightActionGroupData[]) => groups.map((g) => g.actions.map((a) => a.id));
const names = (groups: SpotlightActionGroupData[]) => groups.map((g) => g.group);
const NONE: ReadonlySet<string> = new Set();

describe('rankPalette', () => {
  const GROUPS = [
    group('Observe', row('topology', 'Topology')),
    group('Messaging', row('subs', 'Subscriptions'), row('dead', 'Dead letters')),
    group('Console', row('scheme', 'Switch colour scheme')),
  ];

  it('returns the groups as given for an empty query', () => {
    expect(rankPalette('', GROUPS, NONE)).toBe(GROUPS);
    expect(rankPalette('   ', GROUPS, NONE)).toBe(GROUPS);
  });

  it('ranks equals over starts with over a word start over contains over description over sourced', () => {
    const rows = [
      row('sourced', 'Zeta'),
      row('described', 'Eta', { description: 'about orders' }),
      row('contains', 'Reorders'),
      row('word', 'Cancel order'),
      row('starts', 'Orders queue'),
      row('equals', 'Orders'),
      row('none', 'Nothing here'),
    ];

    const ranked = rankPalette('orders', [group('All', ...rows)], new Set(['sourced']));

    expect(ids(ranked)).toEqual([['equals', 'starts', 'contains', 'described', 'sourced']]);
    // A prefix: both "Orders" labels start with it (in the order they came), then a word start, then contains.
    expect(ids(rankPalette('order', [group('All', ...rows)], NONE))).toEqual([
      ['starts', 'equals', 'word', 'contains', 'described'],
    ]);
  });

  it('reads keywords as a description-level match', () => {
    const ranked = rankPalette(
      'registry',
      [group('G', row('a', 'Schemas', { keywords: ['kafka.schemas', 'registry'] }))],
      NONE,
    );

    expect(ids(ranked)).toEqual([['a']]);
  });

  it('scores a hidden feature exactly as a real view, and keeps it in its own group', () => {
    const groups = [
      group(
        'Configuration',
        row('real', 'Settings'),
        row('hidden', 'Schemas', { description: 'Not available: no registry' }),
      ),
      group('Observe', row('schedules', 'Schedules')),
    ];

    const ranked = rankPalette('sche', groups, NONE);

    // Both start with "sche": Schemas stays in Configuration, and Observe (Schedules) ties it, so order breaks the tie.
    expect(names(ranked)).toEqual(['Configuration', 'Observe']);
    expect(ids(ranked)).toEqual([['hidden'], ['schedules']]);
  });

  it('orders groups by their best row, then as they came', () => {
    const groups = [
      group('First', row('contains', 'A dead end')),
      group('Second', row('starts', 'Dead letters')),
      group('Third', row('also-starts', 'Dead queue')),
    ];

    expect(names(rankPalette('dead', groups, NONE))).toEqual(['Second', 'Third', 'First']);
  });

  it('keeps Console last whatever it matches', () => {
    const groups = [
      group('Console', row('scheme', 'Colour scheme')),
      group('Views', row('s', 'Sch', { description: 'colour' })),
    ];

    expect(names(rankPalette('colour scheme', groups, NONE))).toEqual(['Console']);
    expect(names(rankPalette('colour', groups, NONE))).toEqual(['Views', 'Console']);
  });

  it('lists offers that take whatever is typed after what was found, and before Console', () => {
    const groups = [
      group('Console', row('purge', 'Purge ledger')),
      { ...group('Search live views', row('search', 'Purge ledger')), fallback: true },
      group('Actions', row('found', 'Of a kind', { description: 'purge ledger' })),
    ];

    expect(names(rankPalette('purge ledger', groups, NONE))).toEqual(['Actions', 'Search live views', 'Console']);
  });

  it('drops a group with no match', () => {
    expect(names(rankPalette('topo', GROUPS, NONE))).toEqual(['Observe']);
  });
});
