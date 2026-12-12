import type { NavContribution, RahdarFeature } from './feature.ts';
import { featureStatus, type ClusterFeatures } from './shell/useClusterFeature.ts';
import { NAV_GROUPS, type NavGroupId } from './nav/groups.ts';

export interface NavGroup {
  id: NavGroupId;
  label: string;
  items: NavContribution[];
}

/** Whether the cluster's ledger lets the view be offered: a view with no feature always is (ADR-0258). */
export function offeredOn(item: NavContribution, features: ClusterFeatures | undefined): boolean {
  return featureStatus(features, item.feature).visible;
}

/**
 * The features' views under the kernel's groups (ADR-0070): groups in their fixed order, views in
 * their declared order, and a group none of the features contributes to left out. A view is listed only for a
 * cluster it is offered on ({@link offeredOn}).
 */
export function navGroups(features: RahdarFeature[], ledger: ClusterFeatures | undefined): NavGroup[] {
  const items = features.flatMap((feature) => feature.nav ?? []).filter((item) => offeredOn(item, ledger));
  return NAV_GROUPS.map((group) => ({
    id: group.id,
    label: group.label,
    items: items.filter((item) => item.group === group.id).sort((a, b) => a.order - b.order),
  })).filter((group) => group.items.length > 0);
}
