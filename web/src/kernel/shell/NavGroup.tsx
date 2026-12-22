import { useId, type ReactNode } from 'react';

import styles from './NavGroup.module.css';

/**
 * A group of navigation rows under a heading, shared by the sidebar and every section list. The
 * heading names the group but is not an HTML heading: the page's headings are the page's own. Its text starts
 * on the edge of the labels of the rows under it (`--as-nav-heading-inset`, which the sidebar sets past the
 * rows' icon track). Collapsed (the sidebar's rail), the heading is drawn as a rule in the same box, so the
 * icons below it keep their place, and its name stays available to a screen reader.
 */
export function NavGroup({
  label,
  collapsed = false,
  sticky = false,
  silent = false,
  children,
}: Readonly<{
  label: string;
  collapsed?: boolean;
  sticky?: boolean;
  /** The heading would only repeat an entry under it: it is then the group's name and not drawn. */
  silent?: boolean;
  children: ReactNode;
}>) {
  const headingId = useId();
  if (silent) {
    return (
      <div role="group" aria-label={label} className={styles.group}>
        {children}
      </div>
    );
  }
  return (
    <div role="group" aria-labelledby={headingId} className={styles.group}>
      {/* A plain span: nothing of a Text component's own reset can take the inset's padding away. */}
      <span
        id={headingId}
        className={styles.heading}
        data-sticky={sticky || undefined}
        data-collapsed={collapsed || undefined}
      >
        {label}
      </span>
      {children}
    </div>
  );
}
