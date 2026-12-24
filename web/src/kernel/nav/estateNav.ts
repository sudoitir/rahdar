import { useMemo } from 'react';
import { IconChecklist, IconInbox, IconLayoutDashboard, IconShieldLock } from '@tabler/icons-react';
import { useLocation } from '@tanstack/react-router';

import type { EstateNavContribution, RahdarFeature } from '../feature.ts';
import { useFeatures } from '../features.ts';
import { ESTATE_NAV_GROUPS, type EstateNavGroupId } from './estateGroups.ts';

/**
 * The estate's own pages, which the shell owns rather than a feature (ADR-0235). Inbox has no count here: the header
 * holds it on every page.
 */
export const KERNEL_ESTATE_NAV: readonly EstateNavContribution[] = [
  { group: 'overview', order: 0, label: 'Dashboard', icon: IconLayoutDashboard, path: '' },
  { group: 'activity', order: 10, label: 'Inbox', icon: IconInbox, path: 'inbox', hotkey: 'i' },
  {
    group: 'activity',
    order: 20,
    label: 'Operations',
    icon: IconChecklist,
    path: 'operations',
    keeps: ['tab', 'show'],
  },
  {
    group: 'administration',
    order: 10,
    label: 'Administration',
    icon: IconShieldLock,
    path: 'admin',
    // A team administrator has no use for the rest of Administration, so their entry opens the Teams section, and whoever
    // only manages approvals, legal holds, the audit chain or its destinations gets that one.
    access: [
      { permission: 'user:admin' },
      { permission: 'team:admin', search: { tab: 'teams' } },
      { permission: 'approval:manage', search: { tab: 'approvals' } },
      { permission: 'audit:hold', search: { tab: 'legal-holds' } },
      { permission: 'audit:chain', search: { tab: 'integrity' } },
      { permission: 'audit:forward', search: { tab: 'destinations' } },
    ],
  },
];

export interface EstateNavGroup {
  id: EstateNavGroupId;
  label: string;
  items: EstateNavContribution[];
}

/** Every estate entry: the shell's own, then the enabled features', in no particular order. */
export function estateEntries(features: RahdarFeature[]): EstateNavContribution[] {
  return [...KERNEL_ESTATE_NAV, ...features.flatMap((feature) => feature.estateNav ?? [])];
}

/** The estate's entries under its headings, in their fixed order; a heading with no entry is left out. */
export function estateNavGroups(features: RahdarFeature[]): EstateNavGroup[] {
  const items = estateEntries(features);
  return ESTATE_NAV_GROUPS.map((group) => ({
    id: group.id,
    label: group.label,
    items: items.filter((item) => item.group === group.id).sort((a, b) => a.order - b.order),
  })).filter((group) => group.items.length > 0);
}

export interface EstateView {
  /** The entry the address is under, when there is one. */
  item?: EstateNavContribution;
  /** Its heading's label. */
  groupLabel?: string;
}

/** The path without its leading and trailing slashes, read by index rather than a backtracking pattern. */
function trimSlashes(path: string): string {
  let start = 0;
  let end = path.length;
  while (start < end && path[start] === '/') start += 1;
  while (end > start && path[end - 1] === '/') end -= 1;
  return path.slice(start, end);
}

const CLUSTER = /^\/clusters\/(?!new(?:\/|$))[^/]+/;

/**
 * Which estate entry an address is under: the one whose path is the longest prefix of it, so an approval request
 * is under Approvals and the registration page under Clusters. The Dashboard only at `/`. Null inside a cluster.
 */
export function matchEstate(pathname: string, features: RahdarFeature[]): EstateView | null {
  if (CLUSTER.test(pathname)) return null;
  const rest = trimSlashes(pathname);
  const item = estateEntries(features)
    .filter((n) => (n.path === '' ? rest === '' : rest === n.path || rest.startsWith(`${n.path}/`)))
    .sort((a, b) => b.path.length - a.path.length)[0];
  const groupLabel = item ? ESTATE_NAV_GROUPS.find((g) => g.id === item.group)?.label : undefined;
  return { item, groupLabel };
}

export function useEstateView(): EstateView | null {
  const { pathname } = useLocation();
  const features = useFeatures();
  return useMemo(() => matchEstate(pathname, features), [pathname, features]);
}

/** What an entry opens for the viewer: the search the first held permission gives, or why it cannot be opened. */
export function estateAccess(
  item: EstateNavContribution,
  can: (permission: string) => boolean,
  loading: boolean,
): { search?: Record<string, unknown>; disabledReason?: string } {
  if (!item.access?.length) return {};
  // While grants are still loading the entry is offered: refusing before the answer arrives would claim
  // something that has not been checked.
  if (loading) return { search: item.access[0].search };
  const held = item.access.find((a) => can(a.permission));
  if (held) return { search: held.search };
  return { disabledReason: `Opening ${item.label} needs the ${item.access[0].permission} permission.` };
}
