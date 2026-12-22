import type { ReactNode } from 'react';
import { VisuallyHidden } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { NodeGlyph } from '../../ui/lane/NodeGlyph.tsx';
import classes from './Cause.module.css';
import { sentenceOf, steadyOf, type Trouble, type unwellOf } from './trouble.ts';

/**
 * What a page opens with when something is wrong: the cause in one sentence, in the colour of how bad it is. It is
 * announced without its time and its figures, which move every minute while the cause stays the same.
 */
export function Cause({
  trouble,
  cluster = false,
}: Readonly<{
  trouble: Trouble;
  /** Whether the page spans clusters, so that a trouble says where it is. */
  cluster?: boolean;
}>) {
  const { place, on, clusterName, name, why } = trouble;
  const where = cluster && clusterName && clusterName !== name;
  const beside = [place, on && `on ${on}`, where && `${on ? 'in' : 'on'} ${clusterName}`].filter(Boolean).join(', ');
  return (
    <p className={classes.cause} data-tone={trouble.tone}>
      <VisuallyHidden role="status">{steadyOf(trouble)}</VisuallyHidden>
      {trouble.silent ? <NodeGlyph state="silent" /> : null}
      <Link to={trouble.to} search={trouble.search as never} className={classes.sentence}>
        {sentenceOf(trouble)}
      </Link>
      {beside ? <span className={classes.beside}>{beside}</span> : null}
      {why ? <span className={classes.beside}>{why}.</span> : null}
    </p>
  );
}

/**
 * What the page could not read or may not show, under what it opens with: nothing missing is ever left to be taken for
 * "nothing wrong". Each sentence is said once.
 */
export function Gaps({ said, children }: Readonly<{ said: readonly string[]; children?: ReactNode }>) {
  const once = [...new Set(said)];
  if (once.length === 0 && !children) return null;
  return (
    <ul className={classes.gaps} aria-label="What is not shown">
      {once.map((words) => (
        <li key={words}>{words}</li>
      ))}
      {children ? <li>{children}</li> : null}
    </ul>
  );
}

/**
 * What it opens with when nothing is: one quiet line in the page's own size, on the same edge. `unwell` takes its place
 * when no single thing is to blame but the state is not good either.
 */
export function Calm({
  children,
  beside,
  unwell,
}: Readonly<{ children: string; beside?: string; unwell?: ReturnType<typeof unwellOf> }>) {
  return (
    <p className={`${classes.cause} ${unwell ? '' : classes.quiet}`} data-tone={unwell?.tone}>
      <span className={classes.calm} role="status">
        {unwell?.words ?? children}
      </span>
      {beside ? <span className={classes.beside}>{beside}</span> : null}
    </p>
  );
}
