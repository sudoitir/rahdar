import { Link } from '@tanstack/react-router';

import { NodeGlyph } from '../../ui/lane/NodeGlyph.tsx';
import { MiddleTruncate } from '../../ui/table/index.ts';
import { Beside } from './Beside.tsx';
import classes from './LaneRows.module.css';

/**
 * What a row is about: its name as the link that opens it, then where it is. The place is never what gives way: with too
 * little room the name shortens in its middle, and what else there is to say is left out first.
 */
export function RowName({
  name,
  to,
  search,
  place,
  beside,
  silent = false,
}: Readonly<{
  name: string;
  to: string;
  search?: Record<string, string | number>;
  /** What the name is not found without: its cluster, or a cluster's system. */
  place?: string;
  /** What else there is to say of it, drawn while there is room. */
  beside?: string;
  /** A node that does not answer is marked. */
  silent?: boolean;
}>) {
  const where = [place, beside].filter(Boolean).join(', ');
  return (
    <span className={classes.name} title={where && `${name} ${where}`}>
      {silent ? <NodeGlyph state="silent" /> : null}
      <Link to={to} search={search as never} className={classes.link}>
        <MiddleTruncate text={name} />
      </Link>
      {place ? (
        <span className={`${classes.dim} ${classes.place}`}>
          <MiddleTruncate text={place} />
        </span>
      ) : null}
      {beside ? (
        <span className={classes.rest}>
          <Beside words={place ? `, ${beside}` : beside} />
        </span>
      ) : null}
    </span>
  );
}
