import { Link } from '@tanstack/react-router';

import { Ago } from '../../kernel/time/Ago.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import linkClasses from '../../ui/InlineLink.module.css';
import { Notice } from '../../ui/Notice.tsx';
import type { EstateOverview } from './api.ts';
import classes from './Overview.module.css';
import { count } from './figures.ts';
import { Panel } from './Panel.tsx';

/**
 * The latest audited changes across the clusters whose audit the viewer may read, each opening its event in its
 * cluster's audit. A viewer who may read none of them is told so, not shown an empty list.
 */
export function RecentChanges({ overview, now }: Readonly<{ overview: EstateOverview; now: number }>) {
  const { state, reason, items } = overview.recentChanges;
  let body;
  if (state === 'RESTRICTED') {
    body = (
      <Notice tone="info" title="Restricted">
        {reason ?? 'You may read the audit of none of these clusters, so their recent changes are not shown.'}
      </Notice>
    );
  } else if (state === 'UNAVAILABLE') {
    body = (
      <Notice tone="info" title="Unavailable">
        {reason ?? 'The recent changes could not be read.'}
      </Notice>
    );
  } else if (items.length === 0) {
    body = (
      <EmptyState
        kind="empty"
        title="No recent changes"
        description="No change has been audited recently. Changes made through Rahdar appear here."
      />
    );
  } else {
    body = (
      <ul className={classes.list}>
        {items.map((change) => {
          const what = change.targetName ? `${change.action} ${change.targetName}` : change.action;
          return (
            <li key={`${change.clusterId}:${change.id}`} className={classes.row}>
              <span className={classes.subject}>{change.username}</span>
              <span className={classes.words}>
                <Link
                  to={`/clusters/${change.clusterId}/audit`}
                  search={{ event: change.id }}
                  className={linkClasses.link}
                  title={what}
                  aria-label={what}
                >
                  <span className={classes.target}>{what}</span>
                </Link>{' '}
                <span className={classes.dimmed}>
                  on {change.clusterName} · {change.outcome}
                </span>
              </span>
              <span className={classes.dimmed}>
                <Ago at={change.ts} now={now} />
              </span>
            </li>
          );
        })}
      </ul>
    );
  }
  return (
    <Panel
      title="Recent changes"
      about="The latest audited changes across the clusters whose audit you may read."
      asOf={<Ago at={overview.asOf} now={now} />}
      bound={state === 'OK' ? count(items.length) : undefined}
    >
      {body}
    </Panel>
  );
}
