import { useCan } from '../auth/useCan.ts';
import { useFeatures } from '../features.ts';
import { estateAccess, estateNavGroups } from '../nav/estateNav.ts';
import { NavGroup } from './NavGroup.tsx';
import { NavItem } from './NavItem.tsx';
import styles from './ClusterViewNav.module.css';
import { ICON } from '../../ui/icons.ts';

/**
 * The estate's navigation (ADR-0235): the sidebar on every page that is not about one cluster. The shell's own
 * entries and the enabled features' `estateNav`, under the closed estate headings; a heading with no entry is not
 * shown. An entry the viewer lacks the global permission for stays listed and disabled, with the reason, as a
 * cluster's views do (`ClusterViewNav`).
 */
export function EstateNav({ collapsed }: Readonly<{ collapsed: boolean }>) {
  const groups = estateNavGroups(useFeatures());
  const { can, loading } = useCan();

  return (
    <nav aria-label="Estate" className={styles.nav}>
      {groups.map((group) => (
        <NavGroup
          key={group.id}
          label={group.label}
          collapsed={collapsed}
          silent={group.items.length === 1 || group.items[0].label === group.label}
          sticky
        >
          {group.items.map((item) => {
            const { search, disabledReason } = estateAccess(item, (permission) => can(permission), loading);
            return (
              <NavItem
                key={item.path}
                to={`/${item.path}`}
                search={search}
                exact={item.path === ''}
                label={item.label}
                collapsed={collapsed}
                leading={collapsed ? <item.icon size={ICON.lg} stroke={1.5} /> : undefined}
                trailing={item.Badge ? <item.Badge /> : undefined}
                disabledReason={disabledReason}
              />
            );
          })}
        </NavGroup>
      ))}
    </nav>
  );
}
