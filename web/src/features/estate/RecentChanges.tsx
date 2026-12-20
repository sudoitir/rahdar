import { Link } from '@tanstack/react-router';

import { Ago } from '../../kernel/time/Ago.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import linkClasses from '../../ui/InlineLink.module.css';
import { Notice } from '../../ui/Notice.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import type { EstateOverview } from './api.ts';
import classes from './Overview.module.css';
import { actionWords, count } from './figures.ts';
import { Panel } from './Panel.tsx';

/** Only an outcome that did not succeed is marked; a healthy list stays quiet. */
function OutcomeMark({ outcome }: Readonly<{ outcome: string }>) {
  if (outcome === 'SUCCESS' || outcome === 'SUCCEEDED') return <span />;
  if (outcome === 'FAILURE' || outcome === 'FAILED') return <StatusBadge tone="danger">Failed</StatusBadge>;
  if (outcome === 'PARTIAL') return <StatusBadge tone="warning">Partial</StatusBadge>;
  return <StatusBadge tone="neutral">{actionWords(outcome)}</StatusBadge>;
}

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
        {/* A row of the same shape as the other lists: what changed and when on its line, who and where under it. */}
        {items.map((change) => {
          const action = actionWords(change.action);
          const what = change.targetName ? `${action} ${change.targetName}` : action;
          return (
            <li key={`${change.clusterId}:${change.id}`} className={classes.entry}>
              <span className={classes.entrySubject} title={what}>
                <Link
                  to={`/clusters/${change.clusterId}/audit`}
                  search={{ event: change.id }}
                  className={linkClasses.link}
                >
                  {what}
                </Link>
              </span>
              <OutcomeMark outcome={change.outcome} />
              <span className={classes.dimmed}>
                <Ago at={change.ts} now={now} />
              </span>
              <span className={classes.entryCause}>
                {change.username} on {change.clusterName}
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
