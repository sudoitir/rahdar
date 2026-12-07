import { describe, expect, it } from 'vitest';

import { tokens } from '../../src/sdk/tokens.ts';
import { GALLERY, TOKEN_SECTIONS, parseGallerySearch } from '../../src/ui/gallery/registry.ts';
import { designSystemRoutes, galleryProblems, sharedComponents } from './designSystem.ts';

describe('the design-system registry', () => {
  it('has an entry, or a stated reason, for every shared component of ui/ and the SDK', () => {
    expect(galleryProblems()).toEqual([]);
    expect(sharedComponents()).toEqual(expect.arrayContaining(['Page', 'PageHeader', 'DataTable', 'HoldToConfirm']));
  });

  it('gives every entry a state, and no id twice', () => {
    const ids = GALLERY.map((part) => part.id);
    expect(new Set(ids).size).toBe(ids.length);
    for (const part of GALLERY) {
      expect(part.states.length, part.id).toBeGreaterThan(0);
      const states = part.states.map((state) => state.id);
      expect(new Set(states).size, part.id).toBe(states.length);
    }
  });

  it('shows every public token', () => {
    const shown = new Set<string>(
      Object.values(TOKEN_SECTIONS).flatMap((entries) => entries.map((entry) => entry.name)),
    );
    expect(Object.values(tokens).filter((name) => !shown.has(name))).toEqual([]);
  });

  it('gives the sweep one route per part and state', () => {
    const routes = designSystemRoutes();
    expect(routes).toHaveLength(GALLERY.reduce((sum, part) => sum + part.states.length, 0));
    expect(new Set(routes.map((route) => route.id)).size).toBe(routes.length);
  });

  it('keeps a known part and state in the address and drops an unknown one', () => {
    expect(parseGallerySearch({ part: 'stat', state: 'zero' })).toEqual({ part: 'stat', state: 'zero' });
    expect(parseGallerySearch({ part: 'stat', state: 'nope' })).toEqual({ part: 'stat' });
    expect(parseGallerySearch({ part: 'nope', state: 'zero' })).toEqual({});
  });
});
