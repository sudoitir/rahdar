import { useMemo } from 'react';

import { EmptyState } from '../../ui/EmptyState.tsx';
import { DataTable } from '../../ui/table/index.ts';
import { estateClusterColumns, type ClusterTableRow } from './clusterColumns.tsx';

/** Every cluster in one table, ordered by system and then name, so a system's clusters sit together. */
function clusterRows(clusters: ClusterTableRow[]): ClusterTableRow[] {
  return [...clusters].sort((a, b) => a.systemName.localeCompare(b.systemName) || a.name.localeCompare(b.name));
}

/**
 * The clusters of the estate in one table: it reads the same with one cluster and with two hundred, its columns align
 * across systems, and it stays monochrome while everything is healthy. It is the cards' other view, with a sparkline
 * for every row.
 */
export function ClusterTable({
  clusters,
  now,
  alertingEnabled,
  environmentNames,
}: Readonly<{
  clusters: ClusterTableRow[];
  now: number;
  alertingEnabled: boolean;
  environmentNames: ReadonlyMap<string, string>;
}>) {
  const columns = useMemo(
    () => estateClusterColumns(now, alertingEnabled, environmentNames),
    [now, alertingEnabled, environmentNames],
  );
  const rows = useMemo(() => clusterRows(clusters), [clusters]);
  return (
    <DataTable
      variant="static"
      label="Clusters"
      storageKey="estate.dashboard.clusters"
      columns={columns}
      data={rows}
      rowKey={(c) => c.id}
      empty={<EmptyState kind="empty" title="No clusters" description="No cluster is visible." />}
    />
  );
}
