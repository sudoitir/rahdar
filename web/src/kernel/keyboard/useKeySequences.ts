import { useEffect, useRef } from 'react';
import { useNavigate, useParams } from '@tanstack/react-router';

import { FEATURE_IDS, type EstateNavContribution, type NavContribution } from '../feature.ts';
import { KERNEL_ESTATE_NAV } from '../nav/estateNav.ts';
import { clusterViewPath } from '../nav/viewPath.ts';
import { useFeatures } from '../features.ts';
import { featureStatus, supportedFeaturesLink, type ClusterFeatures } from '../shell/useClusterFeature.ts';
import { notify } from '../../ui/notify.ts';
import { useClusterKinds } from '../shell/useClusterSystem.ts';
import { focusFilter } from './filterShortcut.ts';
import { ignoredForShortcuts, latinKey } from './keys.ts';
import { setShortcutsHelpOpen, singleKeyShortcutsEnabled } from './shortcuts.ts';

/** How long after `g` the view letter is waited for. */
const SEQUENCE_MS = 1200;

const LIST_KEYS: Readonly<Partial<Record<string, string>>> = { j: 'ArrowDown', k: 'ArrowUp' };

const BUILT_IN = new Set<string>(FEATURE_IDS);

/**
 * The views that have a `g` letter: built-in views only — a plugin's letter is ignored, so a plugin
 * can never take a letter an operator already relies on (ADR-0109). A letter whose view the cluster cannot do still
 * answers, with why it is off here (ADR-0258), so it never goes to a page that is not there.
 */
export function viewHotkeys(features: { id: string; nav?: NavContribution[] }[]): Map<string, NavContribution> {
  const out = new Map<string, NavContribution>();
  for (const feature of features) {
    if (!BUILT_IN.has(feature.id)) continue;
    for (const item of feature.nav ?? []) {
      if (item.hotkey && !out.has(item.hotkey)) out.set(item.hotkey, item);
    }
  }
  return out;
}

/** The letter after `g` that opens the estate from any page (ADR-0235); no view or estate entry may take it. */
export const ESTATE_KEY = 'e';

/** The letter after `g` that opens Message search from any page, like {@link ESTATE_KEY}. */
export const SEARCH_KEY = 'w';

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
  ledger: ClusterFeatures | undefined,
  open: (to: string) => void,
): string | undefined {
  if (key === ESTATE_KEY) return '/';
  if (key === SEARCH_KEY) return '/search';
  if (cluster) {
    const item = hotkeys.get(key);
    if (!item) return undefined;
    const status = featureStatus(ledger, item.feature);
    if (status.known && !status.visible) {
      // The view is not there on this cluster: say why, and where to read how to turn it on.
      notify.unavailable({
        subject: item.label,
        reason: status.entry?.reason ?? '',
        onSeeWhy: () => open(supportedFeaturesLink(cluster, item.feature)),
      });
      return undefined;
    }
    return clusterViewPath(cluster, item.path);
  }
  const page = estateKeys.get(key);
  return page ? `/${page.path}` : undefined;
}

/**
 * The single-key shortcuts (ADR-0109, ADR-0235), as one document listener mounted by the shell:
 * `g` then a view's letter goes to that view of the open cluster, `g e` to the estate from anywhere, `g w` to Message search from anywhere, `g` and an
 * estate entry's letter to that page on an estate page, `?` opens the list of shortcuts,
 * `j` and `k` go down and up the list that has the focus, and `/` focuses the view's filter when it has one. All of them are off when the operator turned
 * single-key shortcuts off, and ignored while typing, with a modifier, and inside dialogs and menus.
 */
export function useKeySequences() {
  const navigate = useNavigate();
  const { clusterId } = useParams({ strict: false }) as { clusterId?: string };
  const features = useFeatures();
  const cluster = useClusterKinds(clusterId);
  const ledger = cluster?.features;
  const pendingUntil = useRef(0);
  const estate = estateHotkeys(features);
  const state = useRef({ navigate, clusterId, hotkeys: viewHotkeys(features), estate, ledger });
  state.current = { navigate, clusterId, hotkeys: viewHotkeys(features), estate, ledger };

  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if (!singleKeyShortcutsEnabled() || ignoredForShortcuts(event)) return;
      const key = latinKey(event);
      const { navigate: go, clusterId: cluster, hotkeys, estate: estateKeys, ledger: features } = state.current;

      if (performance.now() < pendingUntil.current) {
        pendingUntil.current = 0;
        const to = sequenceTarget(key, cluster, hotkeys, estateKeys, features, (path) => void go({ to: path }));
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
      // Down and up a list, as the arrows do; the list answers the arrow, whatever moving means to it.
      const arrow = LIST_KEYS[key];
      if (arrow && event.target instanceof Element && event.target.closest('[role="grid"]')) {
        event.preventDefault();
        event.target.dispatchEvent(new KeyboardEvent('keydown', { key: arrow, bubbles: true, cancelable: true }));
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
