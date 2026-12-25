import { useCallback, useEffect, useMemo, useState, useRef } from 'react';
import { Kbd } from '@mantine/core';
import { Spotlight, type SpotlightActionData } from '@mantine/spotlight';
import { useDebouncedValue } from '@mantine/hooks';
import { IconBookmark, IconHistory, IconSearch } from '@tabler/icons-react';
import { useNavigate, useParams } from '@tanstack/react-router';

import { isPollingPaused, setPollingPaused, usePollingPaused } from '../api/polling.ts';
import { useCan } from '../auth/useCan.ts';
import type { EstateNavContribution, ModuleId, PaletteGroup, PaletteSource } from '../feature.ts';
import { useFeatures } from '../features.ts';
import { useClusterPlace } from '../clusters/pluginClusters.ts';
import { useClusterKinds } from './useClusterSystem.ts';
import { featureStatus, supportedFeaturesLink } from './useClusterFeature.ts';
import { navGroups } from '../registry.ts';
import { NAV_GROUPS } from '../nav/groups.ts';
import { clusterViewPath } from '../nav/viewPath.ts';
import { estateAccess, estateNavGroups } from '../nav/estateNav.ts';
import { estateHotkeys, viewHotkeys } from '../keyboard/useKeySequences.ts';
import { keyName } from '../keyboard/keys.ts';
import { setShortcutsHelpOpen, useSingleKeyShortcuts } from '../keyboard/shortcuts.ts';
import { withoutSingleKeys, useActiveShortcuts } from '../../ui/shortcuts.ts';
import { densityToggleLabel, useDensity } from '../../ui/table/density.ts';
import { useColorSchemeToggle } from './useColorSchemeToggle.ts';
import { readRecents } from './recents.ts';
import { CONSOLE_GROUP, rankPalette } from './paletteRank.ts';
import { ICON } from '../../ui/icons.ts';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { PALETTE_CLASSES } from './paletteClasses.ts';
import { searchOf } from '../views/address.ts';
import { useSavedViews } from '../views/api.ts';
import { addressOf, matchViewPage } from '../views/page.ts';
import styles from './CommandPalette.module.css';

/** The clusters feature's group: it lists every cluster whatever was typed, so it ranks by names, not as server-matched. */
const CLUSTERS_GROUP = 'Clusters';

/** A shortcut, as flat keys at the end of a row. */
function Hint({ keys }: Readonly<{ keys: readonly string[] }>) {
  return (
    <span className={styles.hint}>
      {keys.map((key, at) => (
        // The same key twice is a shortcut too (`g g`).
        <Kbd key={`${at}-${key}`} size="xs" className={styles.kbd}>
          {keyName(key)}
        </Kbd>
      ))}
    </span>
  );
}

type Report = (feature: ModuleId, groups: PaletteGroup[]) => void;

/** Mounts one feature's palette source, with a `report` that stays the same across renders. */
function Source({
  feature,
  Palette,
  clusterId,
  query,
  opened,
  onReport,
}: Readonly<{
  feature: ModuleId;
  Palette: PaletteSource;
  clusterId?: string;
  query: string;
  opened: boolean;
  onReport: Report;
}>) {
  const report = useCallback((groups: PaletteGroup[]) => onReport(feature, groups), [feature, onReport]);
  return <Palette clusterId={clusterId} query={query} opened={opened} report={report} />;
}

/**
 * ⌘K across the console: act on what is open, or on a subscription by typing the action and its name, or jump to a view, a recent place, a cluster, or a subscription by name, or
 * search a live view (ADR-0109). Mounted once in the root layout; the shortcut is registered by
 * {@link Spotlight}, and the header's Search button opens it too.
 *
 * The typed query reaches the features' sources, debounced, together with whether the palette is
 * open, so a source searches only while someone is looking — and only what Rahdar already holds.
 * A view the operator may not open is still listed, disabled, with the reason: the rail shows it the
 * same way.
 *
 * Pause is here too, so every header control is reachable from the keyboard without a hotkey of its
 * own (ADR-0052, ADR-0118), and so are the user menu's colour scheme and table density (ADR-0159,
 * ADR-0162).
 */
export function CommandPalette() {
  const navigate = useNavigate();
  const params = useParams({ strict: false }) as { clusterId?: string };
  const clusterId = params.clusterId;
  const place = useClusterPlace(clusterId);
  // What the features find, and the views people saved, are a broker's.
  const brokerId = place === 'plugin' ? undefined : clusterId;
  const paused = usePollingPaused();
  const scheme = useColorSchemeToggle();
  const [density, setDensity] = useDensity();
  const features = useFeatures();
  const cluster = useClusterKinds(clusterId);
  const ledger = cluster?.features;
  const { can, canAnywhere, loading: grantsLoading } = useCan();
  const [query, setQuery] = useState('');
  const [debounced] = useDebouncedValue(query.trim(), 200);
  const [opened, setOpened] = useState(false);
  const [contributed, setContributed] = useState<Partial<Record<ModuleId, PaletteGroup[]>>>({});
  const onReport = useCallback<Report>(
    (feature, groups) => setContributed((prev) => ({ ...prev, [feature]: groups })),
    [],
  );

  // Read when the palette opens: a recent is recorded by every navigation, and re-reading storage on
  // each render would be work for a list nobody is looking at. A cluster's recents are its own; the estate's pages
  // have theirs.
  const scope = clusterId ?? 'estate';
  const [recents, setRecents] = useState<ReturnType<typeof readRecents>>([]);
  useEffect(() => {
    if (opened) setRecents(readRecents(scope));
  }, [opened, scope]);

  const { data: views } = useSavedViews();
  const [singleKey] = useSingleKeyShortcuts();
  const viewLetters = useMemo(() => viewHotkeys(features, place), [features, place]);
  const estateLetters = useMemo(() => estateHotkeys(features), [features]);
  const shortcuts = useActiveShortcuts();
  // A hidden feature is offered from two characters on, and named in its own sidebar group.
  const searching = query.trim().length >= 2;

  const groups = useMemo<PaletteGroup[]>(() => {
    const out: PaletteGroup[] = [];

    if (recents.length > 0) {
      out.push({
        group: 'Recent',
        actions: recents.slice(0, 5).map((r) => ({
          id: `recent-${r.label}`,
          label: r.label,
          description: r.kind,
          // The same icon track as every other row, so the labels share one start edge.
          leftSection: <IconHistory size={ICON.md} stroke={1.5} aria-hidden />,
          onClick: () => navigate({ to: r.to, search: r.search as never }),
        })),
      });
    }

    // What the page itself can do, then what can be done to what it shows. Choosing one opens its dialog, or its page;
    // nothing is ever carried out from here.
    for (const { title, shortcuts: rows } of shortcuts) {
      const offered = rows.filter((row) => row.palette && row.run);
      if (offered.length === 0) continue;
      out.push({
        group: title,
        actions: offered.map((row) => ({
          id: `shortcut-${title}-${row.what}`,
          label: row.what,
          rightSection: singleKey || withoutSingleKeys(row) ? <Hint keys={row.keys[0]} /> : undefined,
          onClick: () => row.run?.(),
        })),
      });
    }
    out.push(...features.flatMap((feature) => contributed[feature.id] ?? []).filter((g) => g.here));

    // A cluster's views open on the open cluster, so outside one only the estate's are offered.
    const openable = (views ?? []).flatMap((view) => {
      const to = addressOf(view.page, brokerId);
      const pageLabel = to && matchViewPage(to, features)?.label;
      return to && pageLabel ? [{ view, to, pageLabel }] : [];
    });
    if (openable.length > 0) {
      out.push({
        group: 'Saved views',
        actions: openable.map(({ view, to, pageLabel }) => ({
          id: `saved-${view.id}`,
          label: view.name,
          description: view.mine ? pageLabel : `${pageLabel}, from ${view.owner}`,
          leftSection: <IconBookmark size={ICON.md} stroke={1.5} aria-hidden />,
          onClick: () => navigate({ to, search: searchOf(view, {}) as never }),
        })),
      });
    }

    const estateRow = (item: EstateNavContribution, hint: boolean): SpotlightActionData => {
      const { search, disabledReason } = estateAccess(item, (permission) => can(permission), grantsLoading);
      const letter = hint && singleKey && item.hotkey && estateLetters.get(item.hotkey) === item ? item.hotkey : null;
      return {
        id: `estate-${item.path || 'dashboard'}`,
        label: item.label,
        description: disabledReason ? `Needs the ${item.access?.[0]?.permission} permission` : undefined,
        leftSection: <item.icon size={ICON.md} stroke={1.5} aria-hidden />,
        rightSection: letter ? <Hint keys={['g', letter]} /> : undefined,
        disabled: Boolean(disabledReason),
        onClick: () => navigate({ to: `/${item.path}`, search: search as never }),
      };
    };

    if (clusterId) {
      // The views under the sidebar's own headings, so a view is found where the sidebar shows it, and a feature
      // this cluster cannot do under the heading it would have (ADR-0258, ADR-0270).
      const hidden = searching
        ? features
            .flatMap((feature) => feature.nav ?? [])
            .filter((item) => {
              const status = featureStatus(ledger, item.feature);
              return item.feature && status.known && !status.visible;
            })
        : [];
      for (const navGroup of NAV_GROUPS) {
        const shown = navGroups(features, ledger, place).find((g) => g.id === navGroup.id)?.items ?? [];
        const missing = hidden.filter((item) => item.group === navGroup.id);
        if (shown.length === 0 && missing.length === 0) continue;
        out.push({
          group: navGroup.label,
          actions: [
            ...shown.map((item): SpotlightActionData => {
              // Offered while grants load: a claim about permission is made only once it is known.
              const blocked =
                !grantsLoading && item.permission !== undefined && !canAnywhere(item.permission, clusterId);
              const letter = singleKey && item.hotkey && viewLetters.get(item.hotkey) === item ? item.hotkey : null;
              return {
                id: `view-${item.path || 'overview'}`,
                label: item.label,
                description: blocked ? `Needs the ${item.permission} permission on this cluster` : undefined,
                leftSection: <item.icon size={ICON.md} stroke={1.5} aria-hidden />,
                rightSection: letter && !blocked ? <Hint keys={['g', letter]} /> : undefined,
                disabled: blocked,
                onClick: () => navigate({ to: clusterViewPath(clusterId, item.path) }),
              };
            }),
            ...missing.map((item): SpotlightActionData => {
              const entry = featureStatus(ledger, item.feature).entry;
              return {
                id: `hidden-${item.path || 'overview'}`,
                label: item.label,
                description: entry?.reason ?? '',
                keywords: item.feature,
                leftSection: <item.icon size={ICON.md} stroke={1.5} aria-hidden />,
                // One phrase for a feature this cluster cannot do, whether its system lacks it or a change could add it.
                rightSection: <StatusBadge tone="neutral">Not on this cluster</StatusBadge>,
                // Not disabled: choosing it is how the operator learns why.
                classNames: { actionLabel: styles.hiddenLabel },
                onClick: () => navigate({ to: supportedFeaturesLink(clusterId, item.feature) }),
              };
            }),
          ],
        });
      }
      // The estate's pages, from any page: an operator in a cluster reaches Settings or Approvals without leaving
      // through the switcher first (ADR-0235).
      out.push({
        group: 'Estate',
        actions: estateNavGroups(features).flatMap((group) => group.items.map((item) => estateRow(item, false))),
      });
    } else {
      for (const group of estateNavGroups(features)) {
        out.push({ group: group.label, actions: group.items.map((item) => estateRow(item, true)) });
      }
    }

    // The clusters, then what the other features' sources return, in composition order and only for features still
    // enabled.
    const sources = features.flatMap((feature) => contributed[feature.id] ?? []).filter((g) => !g.here);
    out.push(
      ...sources.filter((g) => g.group === CLUSTERS_GROUP),
      ...sources.filter((g) => g.group !== CLUSTERS_GROUP),
    );

    out.push({
      group: CONSOLE_GROUP,
      actions: [
        {
          id: 'toggle-auto-refresh',
          label: paused ? 'Resume auto-refresh' : 'Pause auto-refresh',
          description: paused
            ? 'Start refetching on the usual interval again'
            : 'Stop refetching until you resume; does not survive a reload',
          onClick: () => setPollingPaused(!isPollingPaused()),
        },
        {
          id: 'show-shortcuts',
          label: 'Show keyboard shortcuts',
          rightSection: singleKey ? <Hint keys={['?']} /> : undefined,
          onClick: () => setShortcutsHelpOpen(true),
        },
        { id: 'toggle-color-scheme', label: scheme.label, onClick: scheme.toggle },
        {
          id: 'open-design-system',
          label: 'Open the design system',
          description: 'Every shared part and token, in every state',
          onClick: () => navigate({ to: '/design-system' }),
        },
        {
          id: 'toggle-table-density',
          label: densityToggleLabel(density),
          onClick: () => setDensity(density === 'compact' ? 'comfortable' : 'compact'),
        },
      ],
    });
    return out;
  }, [
    clusterId,
    brokerId,
    place,
    navigate,
    paused,
    scheme,
    density,
    setDensity,
    features,
    ledger,
    searching,
    contributed,
    recents,
    views,
    can,
    canAnywhere,
    grantsLoading,
    singleKey,
    viewLetters,
    estateLetters,
    shortcuts,
  ]);

  // What a feature's source returned for this query was matched on the server: it ranks as a match without
  // one of its own words in the label. The clusters are listed in full, so they rank by their names.
  const sourced = useMemo(
    () =>
      new Set(
        features
          .flatMap((feature) => contributed[feature.id] ?? [])
          .filter((g) => g.group !== CLUSTERS_GROUP && !g.here)
          .flatMap((g) => g.actions.map((a) => a.id)),
      ),
    [features, contributed],
  );

  // Mantine chooses the first row as each letter is typed. What the server finds arrives later and may go above it, so
  // the mark moves up with it, unless the operator has moved: Enter opens what is at the top, not what was. Mantine keeps
  // the mark in this attribute, and its own index is already the first.
  const moved = useRef(false);
  const search = useRef<HTMLInputElement>(null);
  useEffect(() => {
    if (!opened || query.trim() === '' || moved.current) return;
    const rows = search.current?.closest('[role="dialog"]')?.querySelectorAll('[data-action]') ?? [];
    rows.forEach((row, at) => {
      if (at === 0) row.setAttribute('data-selected', 'true');
      else row.removeAttribute('data-selected');
    });
  }, [groups, opened, query]);

  return (
    <>
      {features.map((feature) =>
        feature.palette ? (
          <Source
            key={feature.id}
            feature={feature.id}
            Palette={feature.palette}
            clusterId={brokerId}
            query={debounced}
            opened={opened}
            onReport={onReport}
          />
        ) : null,
      )}
      <Spotlight
        actions={groups}
        shortcut={['mod + K']}
        query={query}
        onQueryChange={(typed) => {
          moved.current = false;
          setQuery(typed);
        }}
        onSpotlightOpen={() => setOpened(true)}
        onSpotlightClose={() => setOpened(false)}
        filter={(text, actions) => rankPalette(text, actions as PaletteGroup[], sourced)}
        nothingFound={
          query.trim().length === 1
            ? 'Type one more character to search subscriptions and features.'
            : `Nothing matches "${query.trim()}".${brokerId ? ' To act on a subscription, type the action, then its name.' : ''}`
        }
        highlightQuery
        classNames={PALETTE_CLASSES}
        // Opened by ⌘K all day: it is there at once, not animated in.
        transitionProps={{ duration: 0 }}
        scrollable
        maxHeight={480}
        searchProps={{
          ref: search,
          onKeyDown: (event) => {
            if (event.key === 'ArrowDown' || event.key === 'ArrowUp') moved.current = true;
          },
          placeholder: brokerId
            ? 'Jump to a view, or type an action: pause orders'
            : 'Jump to a view, cluster or subscription…',
          'aria-label': 'Search views, clusters and subscriptions',
          leftSection: <IconSearch size={ICON.md} aria-hidden />,
        }}
      />
    </>
  );
}
