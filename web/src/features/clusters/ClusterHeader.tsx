import { ColorSwatch, Text } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { timesInWords } from '../../kernel/time/time.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { useTitlePart } from '../../kernel/shell/pageTitle.ts';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import linkClasses from '../../ui/InlineLink.module.css';
import { Notice } from '../../ui/Notice.tsx';
import { useCluster, useEnvironments, type ClusterDetail } from './api.ts';
import { HEALTH_WORD } from './clusterHealth.ts';
import styles from './ClusterHeader.module.css';

/**
 * The line's summary: how many nodes, whether they replicate, and the cluster's health in words (the same level the
 * switcher and the Topology strip state), never a claim that everything is reachable. Replication in live and
 * backup pairs is Artemis's: a Kafka cluster replicates per partition, so its line does not call it standalone.
 */
function clusterMeta({ topology, health, system }: ClusterDetail): string {
  const nodeCount = topology.nodes.reduce((n, node) => n + node.endpoints.length, 0);
  const hasPair = topology.nodes.some((n) => n.endpoints.length > 1);
  const pairs = hasPair ? 'replication' : 'standalone';
  return [
    `${nodeCount} node${nodeCount === 1 ? '' : 's'}`,
    system?.id === 'artemis' ? pairs : null,
    health.level === 'UNKNOWN'
      ? 'not yet contacted'
      : (HEALTH_WORD[health.level as keyof typeof HEALTH_WORD] ?? health.level).toLowerCase(),
  ]
    .filter((part) => part !== null)
    .join(' · ');
}

/**
 * Above every view of a cluster (`cluster.header`): the cluster's facts at the end of the shell's
 * context line (`data-context-line`), its environment beside the environment's colour and what is
 * known of its nodes and health and, when it is not healthy, what is wrong in one line that ends in an ellipsis, then a
 * notice for a capability the connection lacks, below the line.
 *
 * The name is not repeated here: the breadcrumb at the line's start already says it, and the facts
 * are named for it. It holds no heading. Each view's `PageHeader` renders the page's one h1
 * (ADR-0163). How current the data is stays with the shell's freshness indicator, which answers it
 * for every route.
 */
export function ClusterHeader({ clusterId }: Readonly<{ clusterId: string }>) {
  const { data, isPending, isError, error, refetch } = useCluster(clusterId);
  const environments = useEnvironments();
  // Times in the notes are shown in the display zone, and repainted when it changes.
  useDisplayZone();
  // The cluster's name, for the shell's title and breadcrumb (ADR-0109).
  useTitlePart('cluster', data?.name);

  // The facts' own box, holding the line's height, so the page below does not move when the cluster arrives.
  if (isPending) {
    return (
      <div className={styles.strip} data-context-line>
        <LoadingState label="Loading the cluster" variant="inline" />
      </div>
    );
  }
  if (isError) return <ErrorState error={error} onRetry={() => void refetch()} />;

  const environment = environments.data?.find((e) => e.id === data.environmentId);
  const meta = clusterMeta(data);
  const critical = data.health.splitBrain === 'CRITICAL';
  // What is wrong, in the one line the page already holds for the cluster's facts: a health that changes after the page has
  // drawn changes words in that line and moves nothing. The full list is the topology's Needs attention list.
  const notes = data.health.level !== 'OK' ? data.health.notes.map((n) => timesInWords(n)) : [];
  const note = notes.length === 0 ? null : (critical ? 'Two nodes are live in one pair: ' : '') + notes.join('; ');

  return (
    <>
      <fieldset aria-label={`Cluster ${data.name}`} className={styles.strip} data-context-line>
        {environment ? (
          <>
            <Text component="span" size="xs" className={styles.environment}>
              <ColorSwatch component="span" color={environment.colour ?? 'var(--as-border)'} size="0.625rem" />
              {environment.name}
            </Text>
            <span aria-hidden="true">·</span>
          </>
        ) : null}
        <Text component="span" size="xs" className={styles.meta}>
          {meta}
        </Text>
        {note ? (
          <>
            <span aria-hidden="true">–</span>
            <Text
              component="span"
              size="xs"
              className={styles.note}
              role={critical ? 'alert' : 'status'}
              data-tone={critical ? 'danger' : 'warning'}
              title={note}
            >
              {note}
            </Text>
            {data.health.credentialRejections.length > 0 ? (
              <Link to={`/clusters/${clusterId}/settings?tab=clusters-connection`} className={linkClasses.link}>
                Open the connection settings
              </Link>
            ) : (
              <Link to={`/clusters/${clusterId}/topology`} className={linkClasses.link}>
                Details
              </Link>
            )}
          </>
        ) : null}
      </fieldset>

      {data.features.stale && data.features.assessedAt ? (
        <Notice title="This cluster's features are from its last check" tone="warning">
          <Text size="sm">
            Rahdar could not reach the cluster at its last check, so what it can do is as of{' '}
            {timesInWords(data.features.assessedAt)}.
          </Text>
        </Notice>
      ) : null}
    </>
  );
}
