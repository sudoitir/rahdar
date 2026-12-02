import { useMemo } from 'react';
import { Text } from '@mantine/core';

import { EmptyState } from '../../ui/EmptyState.tsx';
import { Section } from '../../ui/Section.tsx';
import { DataTable } from '../../ui/table/index.ts';
import type { EstateOverview } from './api.ts';
import { estateClusterColumns, type ClusterTableRow } from './clusterColumns.tsx';

/** Every cluster in one table, ordered by system and then name, so a system's clusters sit together. */
export function clusterRows(overview: EstateOverview): ClusterTableRow[] {
  return overview.systems
    .flatMap(({ system, clusters }) => clusters.map((c) => ({ ...c, systemName: system.name })))
    .sort((a, b) => a.systemName.localeCompare(b.systemName) || a.name.localeCompare(b.name));
}

/**
 * The clusters of the estate in one table: it reads the same with one cluster and with twenty, its columns align
 * across systems, and it stays monochrome while everything is healthy.
 */
export function ClusterTable({ overview, now }: Readonly<{ overview: EstateOverview; now: number }>) {
  const columns = useMemo(() => estateClusterColumns(now, overview.alertingEnabled), [now, overview.alertingEnabled]);
  const rows = useMemo(() => clusterRows(overview), [overview]);
  return (
    <Section title="Clusters">
      <DataTable
        variant="static"
        label="Clusters"
        storageKey="estate.dashboard.clusters"
        columns={columns}
        data={rows}
        rowKey={(c) => c.id}
        empty={<EmptyState kind="empty" title="No clusters" description="No cluster is visible." />}
      />
      {overview.clustersTruncated > 0 ? (
        <Text size="sm" c="dimmed">
          {overview.clustersTruncated} more {overview.clustersTruncated === 1 ? 'cluster is' : 'clusters are'} not
          listed. Open Clusters in the sidebar to see them all.
        </Text>
      ) : null}
    </Section>
  );
}
