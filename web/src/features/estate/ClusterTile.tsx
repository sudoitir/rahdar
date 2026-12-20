import { useId } from 'react';
import { Link } from '@tanstack/react-router';
import { VisuallyHidden } from '@mantine/core';

import linkClasses from '../../ui/InlineLink.module.css';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { severityOf, type AttentionRowData } from './attentionVerdict.ts';
import { attentionBadgeOf, badgeOf, causeLine, type Cluster } from './clusterState.ts';
import classes from './Clusters.module.css';
import { measure } from './figures.ts';

/** A healthy cluster in one row: its name, its environment, how many nodes answer, its backlog and how current it is. */
export function ClusterTile({
  cluster: c,
  environmentName,
  now,
}: Readonly<{ cluster: Cluster; environmentName?: string; now: number }>) {
  const id = useId();
  const backlog = measure(c.backlog);
  const freshness = c.freshness.state === 'LIVE' ? 'Live' : badgeOf(c, now).word;
  const sentence = `${c.name}${environmentName ? `, ${environmentName}` : ''}: healthy, ${c.nodes.reachable} of ${c.nodes.total} nodes, backlog ${backlog.text}, ${freshness}.`;
  return (
    <li className={classes.tile}>
      <VisuallyHidden id={id}>{sentence}</VisuallyHidden>
      <span className={classes.tileTop}>
        <Link to={`/clusters/${c.id}`} className={linkClasses.link} aria-describedby={id}>
          {c.name}
        </Link>
        <span className={classes.dim}>{freshness}</span>
      </span>
      <span className={classes.tileBottom}>
        <span className={classes.dim}>{environmentName ?? ' '}</span>
        <span className={classes.dim}>
          {c.nodes.reachable} of {c.nodes.total} nodes
        </span>
        <span className={classes.figure}>{backlog.text}</span>
      </span>
    </li>
  );
}

/** A cluster that needs attention beyond the cards' cap: its name, its state and its cause on one line. */
export function AttentionTile({
  cluster: c,
  now,
  finding,
  stalled,
}: Readonly<{ cluster: Cluster; now: number; finding?: AttentionRowData; stalled?: readonly string[] }>) {
  const badge = attentionBadgeOf(c, now, finding ? severityOf(finding) : undefined);
  return (
    <li className={classes.tile} data-tone={badge.tone}>
      <span className={classes.tileTop}>
        <Link to={`/clusters/${c.id}`} className={linkClasses.link}>
          {c.name}
        </Link>
        <StatusBadge tone={badge.tone}>{badge.word}</StatusBadge>
      </span>
      <span className={classes.tileBottom}>
        <span className={classes.cause}>{causeLine(c, now, stalled)}</span>
      </span>
    </li>
  );
}
