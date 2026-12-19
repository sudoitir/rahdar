import { describe, expect, it } from 'vitest';

import { CONTRACT, defineFeature } from '../feature.ts';
import { estateNavGroups } from './estateNav.ts';

const Icon = () => null;

describe('estateNavGroups', () => {
  it("lists a plugin's entry under Messaging, after the heading's own order, and another under Plugins", () => {
    const plugin = defineFeature({
      contract: CONTRACT,
      id: 'acme-notes',
      estateNav: [
        { group: 'messaging', order: 50, label: 'Notes', icon: Icon, path: 'p/acme-notes/estate' },
        { group: 'plugins', order: 10, label: 'Notes admin', icon: Icon, path: 'p/acme-notes/admin' },
      ],
    });

    const groups = estateNavGroups([plugin]);

    expect(groups.find((group) => group.id === 'messaging')?.items.map((item) => item.label)).toEqual(['Notes']);
    expect(groups.find((group) => group.id === 'plugins')?.items.map((item) => item.label)).toEqual(['Notes admin']);
  });
});
