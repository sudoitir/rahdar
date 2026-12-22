import { Link } from '@tanstack/react-router';

import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { useFiringCounts } from './api.ts';
import classes from './Alerting.module.css';
import { formatNumber } from '../../ui/number.ts';

/**
 * How many alerts are firing across every cluster, in the application header (`shell.header`), leading to the
 * estate's Alerts page; nothing while none are.
 */
export function FiringTotal() {
  const counts = useFiringCounts();
  const total = (counts.data ?? []).reduce((sum, c) => sum + c.firing, 0);
  const words = `${formatNumber(total)} ${total === 1 ? 'alert' : 'alerts'}`;
  // The name starts with the words on the screen, so a reader who says them reaches the link (WCAG 2.5.3).
  return total > 0 ? (
    <Link to="/alerts" className={classes.firingTotal} aria-label={`${words} firing: open Alerts`}>
      <StatusBadge tone="danger">{words}</StatusBadge>
    </Link>
  ) : null;
}
