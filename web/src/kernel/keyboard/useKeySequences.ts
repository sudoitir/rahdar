import { useEffect, useRef } from 'react';
import { useNavigate, useParams } from '@tanstack/react-router';

import { FEATURE_IDS, type EstateNavContribution, type NavContribution, type RahdarFeature } from '../feature.ts';
import { KERNEL_ESTATE_NAV } from '../nav/estateNav.ts';
import { clusterViewPath } from '../nav/viewPath.ts';
import { useFeatures } from '../features.ts';
import { featureStatus, supportedFeaturesLink, type ClusterFeatures } from '../shell/useClusterFeature.ts';
import { viewsOf } from '../registry.ts';
import { useClusterPlace, type ClusterPlace } from '../clusters/pluginClusters.ts';
import { notify } from '../../ui/notify.ts';
import { useClusterKinds } from '../shell/useClusterSystem.ts';
import { focusFilter } from './filterShortcut.ts';
import { activeShortcuts, useShortcuts, type Shortcut } from '../../ui/shortcuts.ts';
import { belongsElsewhere, ignoredForShortcuts, latinKey } from './keys.ts';
import { setShortcutsHelpOpen, singleKeyShortcutsEnabled } from './shortcuts.ts';

/** How long after `g` the view letter is waited for. */
const SEQUENCE_MS = 1200;

/** Single keys a list answers under another name: `j` and `k` are its arrows, `.` its menu key. */
const LIST_KEYS: Readonly<Partial<Record<string, KeyboardEventInit>>> = {
  j: { key: 'ArrowDown' },
  k: { key: 'ArrowUp' },
  '.': { key: 'F10', shiftKey: true },
};

const BUILT_IN = new Set<string>(FEATURE_IDS);

/**
 * The views that have a `g` letter: built-in views only — a plugin's letter is ignored, so a plugin
 * can never take a letter an operator already relies on (ADR-0109). A letter whose view the cluster cannot do still
 * answers, with why it is off here (ADR-0258), so it never goes to a page that is not there.
 */
export function viewHotkeys(
  features: Pick<RahdarFeature, 'id' | 'nav' | 'kindPages'>[],
  place: ClusterPlace = 'broker',
): Map<string, NavContribution> {
  const out = new Map<string, NavContribution>();
  for (const item of viewsOf(
    features.filter((feature) => BUILT_IN.has(feature.id)),
    place,
  )) {
    if (item.hotkey && !out.has(item.hotkey)) out.set(item.hotkey, item);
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

/** Whether the event is this combination, whose first key is `mod`. */
function isModified(event: KeyboardEvent, combo: string[] | undefined): boolean {
  if (combo?.[0] !== 'mod' || event.altKey) return false;
  const key = combo[combo.length - 1];
  return event.shiftKey === combo.includes('Shift') && latinKey(event).toLowerCase() === key.toLowerCase();
}

/** Runs the shortcut a part on screen registered for the key, and keeps the key from the browser if it did something. */
function answer(event: KeyboardEvent, matches: (shortcut: Shortcut) => boolean) {
  const shortcut = activeShortcuts()
    .flatMap((group) => group.shortcuts)
    .find((s) => s.run && matches(s));
  if (shortcut && shortcut.run?.() !== false) event.preventDefault();
}

/** The shortcuts that work on every page. ⌘K is the palette's own. */
function useShellShortcuts(toggleNav: () => void) {
  useShortcuts({
    title: 'Everywhere',
    order: 0,
    shortcuts: [
      { what: 'Search, jump, or act', keys: [['mod', 'K']] },
      { what: 'Collapse or expand the sidebar', keys: [['mod', 'B']], run: toggleNav },
      { what: 'Go to the estate', keys: [['g', ESTATE_KEY]] },
      { what: 'Go to Message search', keys: [['g', SEARCH_KEY]] },
      { what: 'Show this list', keys: [['?']], run: () => setShortcutsHelpOpen(true) },
      // Only when the view has a filter: elsewhere `/` stays the browser's (Firefox's quick find).
      { what: "Focus the view's filter", keys: [['/']], run: focusFilter },
    ],
  });
}

/**
 * The console's one key listener (ADR-0109, ADR-0235), on the document and mounted by the shell. It answers `g` then a
 * view's letter, a list's `j`, `k` and `.`, and every shortcut a part on screen registered with `useShortcuts`. Single
 * keys are off when the operator turned them off; every key is left alone while typing and inside dialogs and menus.
 */
export function useKeySequences(toggleNav: () => void) {
  useShellShortcuts(toggleNav);
  const navigate = useNavigate();
  const { clusterId } = useParams({ strict: false }) as { clusterId?: string };
  const features = useFeatures();
  const cluster = useClusterKinds(clusterId);
  const ledger = cluster?.features;
  const place = useClusterPlace(clusterId);
  const hotkeys = viewHotkeys(features, place);
  const pendingUntil = useRef(0);
  const estate = estateHotkeys(features);
  const state = useRef({ navigate, clusterId, hotkeys, estate, ledger });
  state.current = { navigate, clusterId, hotkeys, estate, ledger };

  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.ctrlKey || event.metaKey) {
        if (!belongsElsewhere(event)) answer(event, (shortcut) => isModified(event, shortcut.keys[0]));
        return;
      }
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
      // In a list, j, k and . are its own keys by another name: the list answers them as it answers those.
      const inList = LIST_KEYS[key];
      if (inList && event.target instanceof Element && event.target.closest('[role="grid"]')) {
        event.preventDefault();
        event.target.dispatchEvent(new KeyboardEvent('keydown', { ...inList, bubbles: true, cancelable: true }));
        return;
      }
      answer(event, (shortcut) => shortcut.keys[0]?.length === 1 && shortcut.keys[0][0] === key);
    };
    document.addEventListener('keydown', onKeyDown);
    return () => document.removeEventListener('keydown', onKeyDown);
  }, []);
}
