import { Link } from '@tanstack/react-router';

import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { useFiringCounts } from './api.ts';
import classes from './Alerting.module.css';

/**
 * How many alerts are firing across every cluster, in the application header (`shell.header`), leading to the
 * estate's Alerts page; nothing while none are.
 */
export function FiringTotal() {
  const counts = useFiringCounts();
  const total = (counts.data ?? []).reduce((sum, c) => sum + c.firing, 0);
  return total > 0 ? (
    <Link to="/alerts" className={classes.firingTotal} aria-label={`${total} firing: open Alerts`}>
      <StatusBadge tone="danger">{`${total} firing`}</StatusBadge>
    </Link>
  ) : null;
}
