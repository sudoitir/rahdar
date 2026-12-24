import type { ReactNode } from 'react';

import classes from './WithSide.module.css';

/**
 * A page of one main column with a panel beside it that stays in view: a form and what it adds up to, a record and what
 * to decide about it. The two always end on the page's own edges, whatever its width.
 */
export function WithSide({
  side,
  sideLabel,
  sideFirst = false,
  children,
}: Readonly<{
  side: ReactNode;
  /** Names the panel for assistive technology. */
  sideLabel: string;
  /** Too narrow for both, the panel comes before the column: it holds what the page is for. */
  sideFirst?: boolean;
  children: ReactNode;
}>) {
  return (
    <div className={classes.frame}>
      <div className={classes.root} data-side-first={sideFirst || undefined} data-with-side>
        <div className={classes.main}>{children}</div>
        <aside className={classes.side} aria-label={sideLabel}>
          {side}
        </aside>
      </div>
    </div>
  );
}

/** The groups of a form, each a `Section`: side by side where the page has room, never one field across all of it. */
export function FieldGroups({ children }: Readonly<{ children: ReactNode }>) {
  return (
    <div className={classes.groups} data-field-groups>
      {children}
    </div>
  );
}

/** The buttons that end a form, always in view, with what stopped it over them. */
export function FormFoot({ notice, children }: Readonly<{ notice?: ReactNode; children: ReactNode }>) {
  return (
    <div className={classes.foot}>
      {notice ? <div className={classes.notice}>{notice}</div> : null}
      {children}
    </div>
  );
}
