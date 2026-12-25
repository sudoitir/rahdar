import { useCan } from '../auth/useCan.ts';
import { useClusterPlace } from '../clusters/pluginClusters.ts';
import { useFeatures } from '../features.ts';
import { clusterViewPath } from '../nav/viewPath.ts';
import { navGroups } from '../registry.ts';
import { ledgerOfSummary, useClusterKindsQuery, useClusterSummary } from './useClusterSystem.ts';
import { NavGroup } from './NavGroup.tsx';
import { NavItem } from './NavItem.tsx';
import styles from './ClusterViewNav.module.css';
import { ICON } from '../../ui/icons.ts';

/**
 * The per-cluster view nav (ADR-0034), grouped (ADR-0070). Each enabled feature contributes its
 * views to one of the kernel's groups; a group with no enabled view is not shown. Expanded, a group
 * has a visible title; collapsed, a rule in the title's place, and its title stays available to a screen reader. The title
 * names its group but is not a heading: the page's headings are the page's own, starting at its one h1.
 * A view the operator lacks the read permission for stays listed and disabled, with the reason:
 * a missing entry would read as a product that cannot do it. Only rendered while a cluster is the
 * active route.
 */
export function ClusterViewNav({ clusterId, collapsed }: Readonly<{ clusterId: string; collapsed: boolean }>) {
  const { data: cluster, isPending, isError } = useClusterKindsQuery(clusterId);
  // A cluster whose own read failed keeps its views, from what the clusters list says of it: the operator leaves a
  // failed view the way they came, not through an empty sidebar.
  const summary = useClusterSummary(isError ? clusterId : undefined);
  const ledger = cluster?.features ?? (summary ? ledgerOfSummary(summary) : undefined);
  const place = useClusterPlace(clusterId);
  const groups = navGroups(useFeatures(), ledger, place);
  // While grants are still loading the entries are offered: refusing before the answer arrives
  // would claim something that has not been checked.
  const { canAnywhere, loading } = useCan();

  // Until the cluster says which system it runs, nothing is listed: the views of every system, replaced a moment later by
  // the ones this system has, would be a list that jumps. Entries that arrive move nothing already on screen. A cluster
  // that could not be read leaves the list empty and is not busy: the page says why, and nothing is still loading.
  if (!ledger && place !== 'plugin')
    return <nav aria-label="Cluster views" aria-busy={isPending || undefined} className={styles.nav} />;

  return (
    <nav aria-label="Cluster views" className={styles.nav}>
      {groups.map((group) => (
        <NavGroup
          key={group.id}
          label={group.label}
          collapsed={collapsed}
          silent={group.items.length === 1 || group.items[0].label === group.label}
          sticky
        >
          {group.items.map((item) => (
            <NavItem
              key={item.path}
              to={clusterViewPath(clusterId, item.path)}
              // The cluster's own address is the Overview's: open only there, not under every view.
              exact={item.path === ''}
              label={item.label}
              collapsed={collapsed}
              leading={collapsed ? <item.icon size={ICON.lg} stroke={1.5} /> : undefined}
              trailing={item.Badge ? <item.Badge clusterId={clusterId} /> : undefined}
              disabledReason={
                item.permission && !loading && !canAnywhere(item.permission, clusterId)
                  ? `Opening ${item.label} needs the ${item.permission} permission on this cluster.`
                  : undefined
              }
            />
          ))}
        </NavGroup>
      ))}
    </nav>
  );
}
