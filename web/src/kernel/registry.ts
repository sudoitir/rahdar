import type { NavContribution, RahdarFeature } from './feature.ts';
import { featureStatus, type ClusterFeatures } from './shell/useClusterFeature.ts';
import type { ClusterPlace } from './clusters/pluginClusters.ts';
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

/** The views a cluster can have: a broker's, or those of a cluster whose kind a plugin adds. */
export function viewsOf(
  features: readonly Pick<RahdarFeature, 'nav' | 'kindPages'>[],
  place: ClusterPlace,
): NavContribution[] {
  return features.flatMap((feature) => (place === 'plugin' ? feature.kindPages : feature.nav) ?? []);
}

/**
 * The features' views under the kernel's groups (ADR-0070): groups in their fixed order, views in
 * their declared order, and a group none of the features contributes to left out. A view is listed only for a
 * cluster it is offered on ({@link offeredOn}); a cluster whose kind a plugin adds has no ledger, and all of its views.
 */
export function navGroups(
  features: RahdarFeature[],
  ledger: ClusterFeatures | undefined,
  place: ClusterPlace = 'broker',
): NavGroup[] {
  const items = viewsOf(features, place).filter((item) => place === 'plugin' || offeredOn(item, ledger));
  return NAV_GROUPS.map((group) => ({
    id: group.id,
    label: group.label,
    items: items.filter((item) => item.group === group.id).sort((a, b) => a.order - b.order),
  })).filter((group) => group.items.length > 0);
}
