import { describe, expect, it } from 'vitest';

import { ESTATE_KEY, SEARCH_KEY, estateHotkeys, viewHotkeys } from '../kernel/keyboard/useKeySequences.ts';
import { KERNEL_ESTATE_NAV } from '../kernel/nav/estateNav.ts';
import { FEATURES } from './features.ts';

describe('view letters (ADR-0109)', () => {
  it('are unique among the built-in views, and every one is a single lowercase letter', () => {
    const letters = FEATURES.flatMap((f) => f.nav ?? []).flatMap((n) => (n.hotkey ? [n.hotkey] : []));
    expect(new Set(letters).size).toBe(letters.length);
    for (const letter of letters) expect(letter).toMatch(/^[a-z]$/);
    expect(viewHotkeys(FEATURES).size).toBe(letters.length);
  });

  it('leave e to the estate, which g e opens from any page (ADR-0235)', () => {
    const view = FEATURES.flatMap((f) => f.nav ?? []).flatMap((n) => (n.hotkey ? [n.hotkey] : []));
    const estate = [...KERNEL_ESTATE_NAV, ...FEATURES.flatMap((f) => f.estateNav ?? [])].flatMap((n) =>
      n.hotkey ? [n.hotkey] : [],
    );
    expect(view).not.toContain(ESTATE_KEY);
    expect(estate).not.toContain(ESTATE_KEY);
  });

  it('leave w to Message search, which g w opens from any page, so no cluster view takes it', () => {
    const view = FEATURES.flatMap((f) => f.nav ?? []).flatMap((n) => (n.hotkey ? [n.hotkey] : []));
    expect(view).not.toContain(SEARCH_KEY);
    expect(estateHotkeys(FEATURES).get(SEARCH_KEY)?.path).toBe('search');
  });

  it('are unique among the estate entries, which take letters only on estate pages', () => {
    const letters = [...KERNEL_ESTATE_NAV, ...FEATURES.flatMap((f) => f.estateNav ?? [])].flatMap((n) =>
      n.hotkey ? [n.hotkey] : [],
    );
    expect(new Set(letters).size).toBe(letters.length);
    expect([...estateHotkeys(FEATURES).keys()].sort()).toEqual(['c', 'i', 'l', 's', 'w']);
  });
});
