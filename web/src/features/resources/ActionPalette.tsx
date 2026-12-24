import { useCallback, useEffect, useMemo, useState } from 'react';
import { useLocation } from '@tanstack/react-router';
import type { SpotlightActionData } from '@mantine/spotlight';

import { PaletteActions, type PaletteAction } from '../../kernel/actions/PaletteActions.tsx';
import type { SubscriptionTarget } from '../../kernel/actions/types.ts';
import { refOf, subscriptionId } from '../../kernel/api/resourceId.ts';
import type { PaletteGroup, PaletteSource } from '../../kernel/feature.ts';
import { PALETTE_ROW } from '../../kernel/shell/paletteClasses.ts';
import { useClusterKinds } from '../../kernel/shell/useClusterSystem.ts';
import { useSubscriptions } from './api.ts';

/** How many subscriptions an action typed with a name is offered for. */
const MATCHES = 3;

/** The subscription the page is about: the one open beside the list, or the one whose messages are shown. */
function useOpenSubscription(clusterId: string | undefined): SubscriptionTarget | null {
  const { pathname, search } = useLocation();
  const kinds = useClusterKinds(clusterId)?.kinds;
  const open = (search as { subscription?: unknown }).subscription;
  const id = useMemo(() => {
    if (!clusterId) return null;
    if (/\/subscriptions\/?$/.test(pathname)) return typeof open === 'string' && open ? open : null;
    const named = /\/subscriptions\/([^/]+)\/messages/.exec(pathname)?.[1];
    if (!named || !kinds?.some((kind) => kind.resourceClass === 'SUBSCRIPTION')) return null;
    return subscriptionId(kinds, decodeURIComponent(named));
  }, [clusterId, pathname, open, kinds]);
  return useMemo(() => (id ? refOf(id) : null), [id]);
}

/** The words of a label start with what was typed: "pur" finds "Purge subscription…". */
const startsAWord = (label: string, typed: string) =>
  label
    .toLowerCase()
    .split(/\s+/)
    .some((word) => word.startsWith(typed));

function rowOf(targetId: string, action: PaletteAction, description?: string): SpotlightActionData {
  return {
    id: `action-${targetId}-${action.id}`,
    label: action.label,
    description: [description, action.hint].filter(Boolean).join(' · ') || undefined,
    leftSection: action.icon,
    classNames: action.tone === 'danger' ? { actionLabel: PALETTE_ROW.danger } : undefined,
    onClick: action.select,
  };
}

/**
 * What can be done to a subscription, in the command palette: to the one the page shows, and, once an action and a name
 * are typed ("pause orders"), to those the name matches. These are the actions of its row menu, with their permissions
 * and their own dialogs: choosing one opens its dialog about that subscription, and nothing is carried out from here.
 */
export const ActionPalette: PaletteSource = ({ clusterId, query, opened, report }) => {
  const here = useOpenSubscription(clusterId);
  const [, verb = '', name = ''] = /^(\S+)\s+(\S.*)$/.exec(query) ?? [];
  const searching = Boolean(clusterId) && opened && name.length >= 2;
  const found = useSubscriptions(clusterId ?? '', { q: name, size: MATCHES }, { enabled: searching, live: false });
  const matches = useMemo<SubscriptionTarget[]>(
    () =>
      searching && !found.isPlaceholderData
        ? (found.data?.data ?? []).map((row) => ({
            id: row.id,
            kind: row.kind,
            name: row.name,
            destination: row.destination,
            snapshot: row,
          }))
        : [],
    [searching, found.data, found.isPlaceholderData],
  );

  const [actions, setActions] = useState<Record<string, PaletteAction[]>>({});
  const onActions = useCallback(
    (id: string, next: PaletteAction[]) => setActions((prev) => ({ ...prev, [id]: next })),
    [],
  );

  useEffect(() => {
    const groups: PaletteGroup[] = [];
    // Before anything is typed, what it copies would only be in the way.
    const mine = here && opened ? (actions[here.id] ?? []).filter((a) => query !== '' || a.section !== 'copy') : [];
    if (here && mine.length > 0) {
      groups.push({ group: here.name, here: true, actions: mine.map((action) => rowOf(here.id, action)) });
    }
    const typed = verb.toLowerCase();
    const others = matches.flatMap((target) =>
      (actions[target.id] ?? [])
        .filter((action) => startsAWord(action.label, typed))
        .map((action) => rowOf(`match-${target.id}`, action, target.name)),
    );
    if (others.length > 0) groups.push({ group: 'Actions', actions: others });
    report(groups);
  }, [here, opened, actions, matches, verb, query, report]);

  if (!clusterId || !opened) return null;
  const targets = [...(here ? [here] : []), ...matches.filter((target) => target.id !== here?.id)];
  return (
    <>
      {targets.map((target) => (
        <PaletteActions
          key={target.id}
          kind="subscription"
          clusterId={clusterId}
          target={target}
          onActions={onActions}
        />
      ))}
    </>
  );
};
