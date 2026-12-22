import { Kbd, Tooltip } from '@mantine/core';
import { IconLayoutSidebarLeftCollapse, IconLayoutSidebarLeftExpand } from '@tabler/icons-react';

import { modShortcut } from '../keyboard/keys.ts';
import { ICON } from '../../ui/icons.ts';
import rows from './NavItem.module.css';
import styles from './NavToggle.module.css';

/**
 * The sidebar's last row, on the geometry of every other (`NavItem`): the icon in the icon track, the label, and
 * the shortcut at the end. On the rail it is the icon alone, named by `aria-label` and a tooltip like every rail
 * row. A real button — `aria-expanded`/`aria-controls` so the collapse is announced. While the window is too
 * narrow for the full sidebar (`forced`) it says why it does nothing: it is `aria-disabled`, not `disabled`, so it
 * keeps its focus and its tooltip, and the reason stays reachable by keyboard. `onToggle` is a no-op while forced
 * (`useNavCollapsed`).
 */
export function NavToggle({
  collapsed,
  forced = false,
  onToggle,
  controls,
}: Readonly<{
  collapsed: boolean;
  /** The window is narrower than the sidebar's threshold, so the rail is not the viewer's choice. */
  forced?: boolean;
  onToggle: () => void;
  controls: string;
}>) {
  const action = collapsed ? 'Expand sidebar' : 'Collapse sidebar';
  const label = forced ? 'Sidebar stays collapsed in a narrow window' : action;
  const Icon = collapsed ? IconLayoutSidebarLeftExpand : IconLayoutSidebarLeftCollapse;
  return (
    <Tooltip
      label={forced ? label : `${label} (${modShortcut('B')})`}
      position="right"
      disabled={!collapsed && !forced}
    >
      <button
        type="button"
        className={`${rows.item} ${styles.toggle}`}
        data-collapsed={collapsed || undefined}
        data-disabled={forced || undefined}
        aria-expanded={!collapsed}
        aria-controls={controls}
        // Expanded, the visible label is the name (the key hint is hidden from it); on the rail the label is not drawn.
        aria-label={collapsed ? label : undefined}
        aria-disabled={forced || undefined}
        aria-keyshortcuts={forced ? undefined : 'Meta+B Control+B'}
        onClick={onToggle}
      >
        {collapsed ? (
          <span className={rows.leading} aria-hidden="true">
            <Icon size={ICON.lg} stroke={1.5} />
          </span>
        ) : null}
        <span className={rows.label}>{label}</span>
        {collapsed || forced ? null : (
          <span className={rows.trailing} aria-hidden="true">
            <Kbd size="xs" className={styles.kbd}>
              {modShortcut('B')}
            </Kbd>
          </span>
        )}
      </button>
    </Tooltip>
  );
}
