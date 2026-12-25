import { Link } from '@tanstack/react-router';

import { absoluteLabel } from '../../kernel/time/time.ts';
import { AUTO, localZone } from '../../kernel/time/timezone.ts';
import linkClasses from '../../ui/InlineLink.module.css';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import type { Column } from '../../ui/table/index.ts';
import type { EstateCluster } from '../../kernel/clusters/estateClusters.ts';
import type { EnvironmentView } from './api.ts';
import { ESTATE_TONE } from './clusterHealth.ts';

const zoneName = (zone: string) => (zone === AUTO ? localZone() : zone);

/** A cluster's name as a link to the cluster. */
const clusterLink = (id: string, name: string) => {
  return (
    <Link to={`/clusters/${id}`} className={linkClasses.link}>
      {name}
    </Link>
  );
};

/** The clusters of every system side by side: health from the cluster's conditions, so systems compare. */
export function clusterColumns(
  environments: ReadonlyMap<string, EnvironmentView>,
  zone: string,
): Column<EstateCluster>[] {
  return [
    {
      id: 'name',
      header: 'Name',
      accessor: (c) => c.name,
      cell: (c) => clusterLink(c.id, c.name),
      kind: 'identifier',
      priority: 'essential',
    },
    { id: 'system', header: 'System', accessor: (c) => c.system, kind: 'text', priority: 'high', max: 20 },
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
      accessor: (c) => c.healthWord,
      cell: (c) => <StatusBadge tone={ESTATE_TONE[c.health]}>{c.healthWord}</StatusBadge>,
      kind: 'status',
      badge: true,
      priority: 'essential',
    },
    { id: 'nodes', header: 'Nodes', accessor: (c) => c.nodeCount ?? '', kind: 'number', priority: 'high' },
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
