import { Link } from '@tanstack/react-router';

import { absoluteLabel } from '../../kernel/time/time.ts';
import { AUTO, localZone } from '../../kernel/time/timezone.ts';
import linkClasses from '../../ui/InlineLink.module.css';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import type { Column } from '../../ui/table/index.ts';
import type { ClusterSummary, EnvironmentView } from './api.ts';
import { HEALTH_TONE, HEALTH_WORD } from './clusterHealth.ts';

const zoneName = (zone: string) => (zone === AUTO ? localZone() : zone);

/** A cluster's name as a link to the cluster. */
const clusterLink = (id: string, name: string) => {
  return (
    <Link to={`/clusters/${id}`} className={linkClasses.link}>
      {name}
    </Link>
  );
};

/** Health in words; a cluster with no known health is one whose brokers are not answering. */
const healthWord = (c: ClusterSummary) => (c.health === 'UNKNOWN' ? 'Not answering' : HEALTH_WORD[c.health]);

/** The clusters of every system side by side: health from the cluster's conditions, so systems compare. */
export function clusterColumns(
  environments: ReadonlyMap<string, EnvironmentView>,
  zone: string,
): Column<ClusterSummary>[] {
  return [
    {
      id: 'name',
      header: 'Name',
      accessor: (c) => c.name,
      cell: (c) => clusterLink(c.id, c.name),
      kind: 'identifier',
      priority: 'essential',
    },
    { id: 'system', header: 'System', accessor: (c) => c.system.name, kind: 'text', priority: 'high', max: 20 },
    {
      id: 'environment',
      header: 'Environment',
      accessor: (c) => environments.get(c.environmentId ?? '')?.name ?? 'None',
      kind: 'text',
      priority: 'high',
      max: 20,
    },
    {
      id: 'health',
      header: 'Health',
      description: 'The cluster’s health from its conditions, the same measure for every system',
      accessor: healthWord,
      cell: (c) => <StatusBadge tone={HEALTH_TONE[c.health]}>{healthWord(c)}</StatusBadge>,
      kind: 'status',
      badge: true,
      priority: 'essential',
    },
    { id: 'nodes', header: 'Nodes', accessor: (c) => c.nodeCount, kind: 'number', priority: 'high' },
    {
      id: 'updated',
      header: 'Updated',
      description: `When the cluster was last changed, in ${zoneName(zone)}`,
      accessor: (c) => absoluteLabel(c.updatedAt),
      kind: 'time',
      priority: 'low',
    },
  ];
}
