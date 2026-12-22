import type { ReactNode } from 'react';

import classes from './Split.module.css';

/**
 * A list, and beside it what the chosen row holds, told apart by one hairline. Each scrolls on its own; the page does
 * not. With no detail the list has the whole width. In a window too narrow for both, a detail the reader opened covers
 * the list, and one the page opened by itself stays away.
 */
export function Split({
  list,
  detail,
  detailLabel,
  offered = false,
}: Readonly<{
  list: ReactNode;
  /** `null` closes the pane. */
  detail: ReactNode;
  detailLabel: string;
  /** The page opened the detail, not the reader. */
  offered?: boolean;
}>) {
  return (
    <div className={classes.split} data-open={detail ? (offered ? 'offered' : 'chosen') : undefined}>
      <div className={classes.list} data-as-pane="">
        {list}
      </div>
      {detail ? (
        <section aria-label={detailLabel} className={classes.detail}>
          {detail}
        </section>
      ) : null}
    </div>
  );
}
