import { Text } from '@mantine/core';
import { useSuspenseQuery } from '@tanstack/react-query';
import { Link, useLocation } from '@tanstack/react-router';

import { clockLabel, timesInWords } from '../../kernel/time/time.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { useTitlePart } from '../../kernel/shell/pageTitle.ts';
import linkClasses from '../../ui/InlineLink.module.css';
import { Notice } from '../../ui/Notice.tsx';
import { branding } from '../../branding.ts';
import { clusterOptions } from './api.ts';

/**
 * Above every view of a cluster (`cluster.header`): the notices that need a row of their own, and nothing at all
 * when the cluster is healthy and its features are current (ADR-0270). The cluster's name, environment, nodes and
 * health are the header's context switcher's.
 *
 * It reads the cluster with a suspending query, so the layout's one `Suspense` holds the whole column back until the
 * cluster is known and these notices arrive in the same commit as the view; a failed read goes to the route's error
 * page. A health that changes after the page has painted inserts or removes a notice: a change the operator must
 * see, announced by the notice itself (an alert for danger, a status otherwise).
 */
export function ClusterHeader({ clusterId }: Readonly<{ clusterId: string }>) {
  const { data } = useSuspenseQuery(clusterOptions(clusterId));
  // Times in the notes are shown in the display zone, and repainted when it changes.
  useDisplayZone();
  // The cluster's name, for the shell's title and breadcrumb (ADR-0109).
  useTitlePart('cluster', data.name);

  // The Overview and Topology open with a health summary that says the same with the same action, so the notice would
  // say it twice there; every other view of the cluster keeps it.
  const pathname = withoutTrailingSlash(useLocation({ select: (location) => location.pathname }));
  const showsHealth = pathname === `/clusters/${clusterId}` || pathname === `/clusters/${clusterId}/topology`;

  const critical = !showsHealth && data.health.splitBrain === 'CRITICAL';
  const notes = data.health.level !== 'OK' ? data.health.notes.map((n) => timesInWords(n)) : [];
  const degraded = !showsHealth && !critical && (data.health.level === 'DEGRADED' || notes.length > 0);
  const action =
    critical || degraded ? (
      data.health.credentialRejections.length > 0 ? (
        <Link to={`/clusters/${clusterId}/settings?tab=clusters-connection`} className={linkClasses.link}>
          Open the connection settings
        </Link>
      ) : (
        <Link to={`/clusters/${clusterId}/topology`} className={linkClasses.link}>
          Open Topology
        </Link>
      )
    ) : null;

  return (
    <>
      {critical ? (
        <Notice tone="danger" title="Two nodes are live in one pair" action={action}>
          {notes.join('; ')}
        </Notice>
      ) : null}
      {degraded ? (
        <Notice tone="warning" title="This cluster is degraded" action={action}>
          {notes.join('; ')}
        </Notice>
      ) : null}
      {data.features.stale && data.features.assessedAt ? (
        <Notice title="This cluster's features are from its last check" tone="warning">
          <Text size="sm">
            {branding.productName} could not reach the cluster at its last check, so what it can do is as of{' '}
            {clockLabel(data.features.assessedAt)}.
          </Text>
        </Notice>
      ) : null}
    </>
  );
}

/** The path without its trailing slashes, without a regex that backtracks on a long run of them. */
function withoutTrailingSlash(path: string): string {
  let end = path.length;
  while (end > 0 && path[end - 1] === '/') end--;
  return path.slice(0, end);
}
