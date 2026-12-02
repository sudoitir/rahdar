import { useEffect, useRef } from 'react';
import { useNavigate, useParams } from '@tanstack/react-router';

import { FEATURE_IDS, type EstateNavContribution, type NavContribution } from '../feature.ts';
import { KERNEL_ESTATE_NAV } from '../nav/estateNav.ts';
import { useFeatures } from '../features.ts';
import { offeredOn } from '../registry.ts';
import { useClusterKinds } from '../shell/useClusterSystem.ts';
import { focusFilter } from './filterShortcut.ts';
import { ignoredForShortcuts, latinKey } from './keys.ts';
import { setShortcutsHelpOpen, singleKeyShortcutsEnabled } from './shortcuts.ts';

/** How long after `g` the view letter is waited for. */
const SEQUENCE_MS = 1200;

const BUILT_IN = new Set<string>(FEATURE_IDS);

/**
 * The views that have a `g` letter: built-in views only — a plugin's letter is ignored, so a plugin
 * can never take a letter an operator already relies on (ADR-0109). A system-only view has no letter on a
 * cluster known to run another system; while the system is not known the letter is offered.
 */
export function viewHotkeys(
  features: { id: string; nav?: NavContribution[] }[],
  systemId?: string,
  classes?: readonly string[],
): Map<string, NavContribution> {
  const out = new Map<string, NavContribution>();
  for (const feature of features) {
    if (!BUILT_IN.has(feature.id)) continue;
    for (const item of feature.nav ?? []) {
      if (systemId && !offeredOn(item, systemId, classes)) continue;
      if (item.hotkey && !out.has(item.hotkey)) out.set(item.hotkey, item);
    }
  }
  return out;
}

/** The letter after `g` that opens the estate from any page (ADR-0235); no view or estate entry may take it. */
export const ESTATE_KEY = 'e';

/**
 * The estate entries that have a `g` letter, live on estate pages only: the shell's own and the built-in
 * features'. A plugin's letter is ignored, as for a cluster's views.
 */
export function estateHotkeys(
  features: { id: string; estateNav?: EstateNavContribution[] }[],
): Map<string, EstateNavContribution> {
  const out = new Map<string, EstateNavContribution>();
  const builtIn = features.filter((feature) => BUILT_IN.has(feature.id)).flatMap((f) => f.estateNav ?? []);
  for (const item of [...KERNEL_ESTATE_NAV, ...builtIn]) {
    if (item.hotkey && item.hotkey !== ESTATE_KEY && !out.has(item.hotkey)) out.set(item.hotkey, item);
  }
  return out;
}

/**
 * Where `g` and `key` lead: the estate from anywhere, a view of the open cluster, or, outside a cluster, an
 * estate page. Undefined when the letter is none of these here.
 */
function sequenceTarget(
  key: string,
  cluster: string | undefined,
  hotkeys: Map<string, NavContribution>,
  estateKeys: Map<string, EstateNavContribution>,
): string | undefined {
  if (key === ESTATE_KEY) return '/';
  if (cluster) {
    const item = hotkeys.get(key);
    return item ? `/clusters/${cluster}/${item.path}` : undefined;
  }
  const page = estateKeys.get(key);
  return page ? `/${page.path}` : undefined;
}

/**
 * The single-key shortcuts (ADR-0109, ADR-0235), as one document listener mounted by the shell:
 * `g` then a view's letter goes to that view of the open cluster, `g e` to the estate from anywhere, `g` and an
 * estate entry's letter to that page on an estate page, `?` opens the list of shortcuts,
 * and `/` focuses the view's filter when it has one. All of them are off when the operator turned
 * single-key shortcuts off, and ignored while typing, with a modifier, and inside dialogs and menus.
 */
export function useKeySequences() {
  const navigate = useNavigate();
  const { clusterId } = useParams({ strict: false }) as { clusterId?: string };
  const features = useFeatures();
  const cluster = useClusterKinds(clusterId);
  const systemId = cluster?.system?.id;
  const classes = cluster?.kinds?.map((k) => k.resourceClass);
  const pendingUntil = useRef(0);
  const estate = estateHotkeys(features);
  const state = useRef({ navigate, clusterId, hotkeys: viewHotkeys(features, systemId, classes), estate });
  state.current = { navigate, clusterId, hotkeys: viewHotkeys(features, systemId, classes), estate };

  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if (!singleKeyShortcutsEnabled() || ignoredForShortcuts(event)) return;
      const key = latinKey(event);
      const { navigate: go, clusterId: cluster, hotkeys, estate: estateKeys } = state.current;

      if (performance.now() < pendingUntil.current) {
        pendingUntil.current = 0;
        const to = sequenceTarget(key, cluster, hotkeys, estateKeys);
        if (to) {
          event.preventDefault();
          void go({ to });
        }
        return;
      }
      if (key === 'g' && !event.shiftKey) {
        pendingUntil.current = performance.now() + SEQUENCE_MS;
        return;
      }
      if (key === '?') {
        event.preventDefault();
        setShortcutsHelpOpen(true);
        return;
      }
      // Only when the view has a filter: elsewhere `/` stays the browser's (Firefox's quick find).
      if (key === '/' && focusFilter()) {
        event.preventDefault();
      }
    };
    document.addEventListener('keydown', onKeyDown);
    return () => document.removeEventListener('keydown', onKeyDown);
  }, []);
}
