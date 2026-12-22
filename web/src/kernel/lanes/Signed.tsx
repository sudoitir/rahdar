import type { ReactNode } from 'react';

import classes from './Signed.module.css';

/** A figure and the sign that says it is not exact: lighter and smaller than the figure, and never apart from it. */
export function Signed({ sign, children }: Readonly<{ sign: string | undefined; children: ReactNode }>) {
  if (!sign) return children;
  return (
    <span className={classes.figure}>
      <span className={classes.sign}>{sign}</span>
      {'\u00a0'}
      {children}
    </span>
  );
}
