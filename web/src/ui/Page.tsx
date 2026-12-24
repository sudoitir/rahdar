import type { ReactNode } from 'react';

import classes from './Page.module.css';

/**
 * The frame of a page: its parts in one column, spaced by the one rhythm (`--as-space-*`): it starts clear of the
 * application header, a group stands apart from the group before it, and a row of controls close to what it controls.
 *
 * <p>`fill` gives the last child the height that remains in the window below the application
 * header, for a view whose last part is a grid or a canvas that should end at the window's edge.
 * Without it the page is as tall as its content.
 */
export function Page({
  fill = false,
  nested = false,
  children,
}: Readonly<{
  /** The last child takes the remaining window height instead of its content height. */
  fill?: boolean;
  /** Inside another page's frame, such as beside its list of sections: the same rhythm, without the page's own margins. */
  nested?: boolean;
  children: ReactNode;
}>) {
  return (
    <div className={classes.page} data-fill={fill || undefined} data-nested={nested || undefined}>
      {children}
    </div>
  );
}
