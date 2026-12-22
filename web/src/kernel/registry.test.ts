import { describe, expect, it } from 'vitest';
import { IconAt } from '@tabler/icons-react';

import { ledger } from '../test/features.ts';
import { CONTRACT, defineFeature, type NavContribution } from './feature.ts';
import type { NavGroupId } from './nav/groups.ts';
import { navGroups } from './registry.ts';

function view(group: NavGroupId, order: number, label: string): NavContribution {
  return { group, order, label, icon: IconAt, path: label.toLowerCase() };
}

describe('navGroups', () => {
  it('lists a view only where the cluster can do the feature it needs (ADR-0258)', () => {
    const features = [
      defineFeature({
        contract: CONTRACT,
        id: 'messages',
        nav: [
          { ...view('messaging', 10, 'Dead letters'), feature: 'dead-letters' },
          { ...view('messaging', 20, 'Transfers'), feature: 'transfers' },
          view('messaging', 30, 'Subscriptions'),
        ],
      }),
    ];
    const labels = (states: Parameters<typeof ledger>[0] | undefined) =>
      navGroups(features, states ? ledger(states) : undefined).flatMap((g) => g.items.map((i) => i.label));

    expect(labels({ 'dead-letters': 'AVAILABLE', transfers: 'AVAILABLE' })).toEqual([
      'Dead letters',
      'Transfers',
      'Subscriptions',
    ]);
    expect(labels({ 'dead-letters': 'NOT_APPLICABLE', transfers: 'UNAVAILABLE' })).toEqual(['Subscriptions']);
    // One the broker refuses the account stays, and its page says why.
    expect(labels({ transfers: 'REFUSED' })).toEqual(['Dead letters', 'Transfers', 'Subscriptions']);
    // Not yet established is shown.
    expect(labels({ transfers: 'UNKNOWN' })).toEqual(['Dead letters', 'Transfers', 'Subscriptions']);
    // Until the cluster has said what it can do, nothing is claimed, so nothing is listed.
    expect(labels(undefined)).toEqual([]);
  });

  it('orders groups by the kernel catalogue and views by their declared order', () => {
    const groups = navGroups(
      [
        defineFeature({ contract: CONTRACT, id: 'events', nav: [view('activity', 10, 'Events')] }),
        defineFeature({
          contract: CONTRACT,
          id: 'resources',
          nav: [view('messaging', 20, 'Later'), view('messaging', 10, 'Queues')],
        }),
      ],
      ledger(),
    );

    expect(groups.map((group) => group.label)).toEqual(['Messaging', 'Activity']);
    expect(groups[0].items.map((item) => item.label)).toEqual(['Queues', 'Later']);
  });

  it('leaves out every group no feature contributes to', () => {
    expect(navGroups([defineFeature({ contract: CONTRACT, id: 'mcp' })], ledger())).toEqual([]);
  });
});
